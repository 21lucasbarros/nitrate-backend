# --- build: compila o jar com Maven ---
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app

# baixa as dependências primeiro: essa camada só é refeita quando o pom.xml muda
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
# os testes de integração precisam do banco; os unitários rodam no CI/local
RUN mvn -B -q package -DskipTests

# --- runtime: só a JRE e o jar ---
FROM eclipse-temurin:25-jre
WORKDIR /app

# o healthcheck do Coolify roda curl ou wget dentro do container, e a imagem do Java 25 não traz nenhum
RUN apt-get update && apt-get install -y --no-install-recommends wget && rm -rf /var/lib/apt/lists/*
RUN useradd --system --uid 10001 nitrate
COPY --from=build /app/target/nitrate-*.jar app.jar
USER nitrate

ENV SPRING_PROFILES_ACTIVE=prod
# Tudo no JAVA_TOOL_OPTIONS, que a JVM lê sozinha. O tamanho do heap fica só aqui: não ponha -Xmx no
# JAVA_OPTS do Coolify, porque a linha de comando ganha do percentual (um -Xmx1g lá deixava 1 GB de
# heap no container de 1,5 GB).
# - heap de até 50% da memória do container: 768 MiB no limite de 1536m, com a outra metade para a
#   memória nativa, o Metaspace e as threads (recomendador híbrido não mantém o grafo inteiro em RAM;
#   em 1 GB, 75% causava OOM-Kill do Linux cgroup ao somar heap + memória nativa/Metaspace/G1)
# - as virtual threads rodam sobre uma thread do sistema por CPU, e o servidor tem 1 vCPU: uma só
#   thread presa (synchronized esperando algo) parava a API inteira. Com 4, sobra folga
# - sem memória, a JVM sai e o Coolify sobe o container de novo, em vez de seguir meio viva
# - antes de sair, grava o heap em /tmp/java_pid1.hprof para ver o que encheu (o restart mantém o
#   arquivo; um novo deploy apaga). Com o arquivo lá, os próximos OOMs não gravam outro
# - `kill -3 1` no terminal do container imprime nos logs o que ocupa o heap, por classe (a imagem
#   só tem a JRE, sem o jcmd)
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+ExitOnOutOfMemoryError -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=/tmp -XX:+PrintClassHistogram -Djdk.virtualThreadScheduler.parallelism=4"

EXPOSE 8080
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar app.jar"]
