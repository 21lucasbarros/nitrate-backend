package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.graph.ConnectionType;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Modela a influência de diretores e atores diferenciando:
 * - Favoritos declarados: adicionados manualmente no perfil (peso moderado, sem dominar o grafo).
 * - Afinidades descobertas: aprendidas automaticamente a partir de todo o diário (exigem
 *   padrão consistente, ponderadas por recência e taxa de aprovação).
 * - Influência contextualizada: o bônus é pleno quando o filme candidato conversa com os gêneros
 *   em que o usuário aprecia aquela pessoa (ou seu gosto geral) e atenuado fora desse contexto,
 *   além de respeitar o protagonismo do ator na obra candidata.
 */
public class PersonAffinityProfile {

    public static final double BONUS_DECLARADO_DIRETOR = 0.30; // até 1.30x
    public static final double BONUS_DECLARADO_ATOR = 0.22;    // até 1.22x
    public static final double BONUS_MAX_DIRETOR = 0.35;       // teto combinado (declarado + descoberto)
    public static final double BONUS_MAX_ATOR = 0.25;          // teto combinado (declarado + descoberto)
    public static final double BONUS_DESCOBERTO_DIRETOR = 0.18;
    public static final double BONUS_DESCOBERTO_ATOR = 0.12;

    private static final int MIN_FILMES_AFINIDADE = 2;
    private static final double SUAVIZACAO_CONFIANCA = 2.0;
    private static final double DIAS_RECENCIA_PERFIL = 365.0;
    private static final double CONTEXTO_MINIMO = 0.35;

    public static final PersonAffinityProfile VAZIO = new PersonAffinityProfile(Map.of(), Map.of(), Map.of(), Map.of());

    private static final class Estatistica {
        int filmesPositivos;
        int filmesAvaliados;
        double pesoPositivo;
        double pesoNegativo;
        final Map<String, Double> generosPositivos = new HashMap<>();

        double confiancaDescoberta() {
            if (filmesPositivos < MIN_FILMES_AFINIDADE) return 0.0;
            return pesoPositivo / (pesoPositivo + pesoNegativo + SUAVIZACAO_CONFIANCA);
        }

        double taxaAprovacao() {
            double total = pesoPositivo + pesoNegativo;
            return total <= 0 ? 1.0 : pesoPositivo / total;
        }
    }

    private final Map<String, Estatistica> diretores;
    private final Map<String, Estatistica> atores;
    private final Map<String, Double> generosDoUsuario;
    private final Map<String, Integer> filmesPositivosPorGenero;

    private PersonAffinityProfile(Map<String, Estatistica> diretores,
                                  Map<String, Estatistica> atores,
                                  Map<String, Double> generosDoUsuario,
                                  Map<String, Integer> filmesPositivosPorGenero) {
        this.diretores = diretores;
        this.atores = atores;
        this.generosDoUsuario = generosDoUsuario;
        this.filmesPositivosPorGenero = filmesPositivosPorGenero;
    }

    /**
     * Constrói o perfil de afinidades a partir de todo o diário (ordenado do mais recente para o mais antigo).
     * Deduplica por filme mantendo a opinião mais recente para que reassistidos não inflam artificialmente a contagem.
     */
    public static PersonAffinityProfile construir(List<Registro> registrosOrdenados, MovieGraph grafo, LocalDate hoje) {
        if (registrosOrdenados == null || registrosOrdenados.isEmpty() || grafo == null) {
            return VAZIO;
        }

        Map<String, Estatistica> diretores = new HashMap<>();
        Map<String, Estatistica> atores = new HashMap<>();
        Map<String, Double> generosDoUsuario = new HashMap<>();
        Map<String, Integer> filmesPositivosPorGenero = new HashMap<>();
        Set<Long> processados = new HashSet<>();

        for (Registro r : registrosOrdenados) {
            // mantém a avaliação mais recente com opinião (ou o único registro)
            if (processados.contains(r.movieId())) continue;
            if (r.rating() == null && !r.liked()) continue;
            processados.add(r.movieId());

            Movie filme = grafo.getMovie(r.movieId());
            if (filme == null) continue;

            long dias = Math.max(0, ChronoUnit.DAYS.between(r.data(), hoje));
            double recencia = 0.55 + 0.45 * Math.exp(-dias / DIAS_RECENCIA_PERFIL);

            boolean positivo = r.positivo();
            boolean negativo = !positivo && r.rating() != null && r.rating() <= 2.5;
            if (!positivo && !negativo) continue; // neutro (2.5-3.0 sem curtida): não distorce afinidade

            double pesoPos = 0.0;
            double pesoNeg = 0.0;
            if (positivo) {
                double nota = r.rating() != null ? 0.5 + 0.1 * r.rating() : 0.85;
                if (r.liked() && r.rating() != null) nota += 0.15;
                pesoPos = nota * recencia;
                for (Genre g : filme.getGenres()) {
                    String chaveGenero = normalizar(g.getName());
                    generosDoUsuario.merge(chaveGenero, pesoPos, Double::sum);
                    filmesPositivosPorGenero.merge(chaveGenero, 1, Integer::sum);
                }
            } else {
                pesoNeg = ((3.0 - r.rating()) / 2.5) * recencia;
            }

            if (filme.getDirector() != null && filme.getDirector().getName() != null) {
                registrar(diretores, normalizar(filme.getDirector().getName()), filme, positivo, pesoPos, pesoNeg, 1.0);
            }

            for (MovieCast mc : filme.getCast()) {
                if (mc.getActor() == null || mc.getActor().getName() == null) continue;
                double papel = mc.getRole().getRelevance();
                registrar(atores, normalizar(mc.getActor().getName()), filme, positivo, pesoPos, pesoNeg, papel);
            }
        }

        return new PersonAffinityProfile(diretores, atores, generosDoUsuario, filmesPositivosPorGenero);
    }

    private static void registrar(Map<String, Estatistica> mapa,
                                  String chave,
                                  Movie filme,
                                  boolean positivo,
                                  double pesoPos,
                                  double pesoNeg,
                                  double fatorPapel) {
        Estatistica est = mapa.computeIfAbsent(chave, k -> new Estatistica());
        est.filmesAvaliados++;
        if (positivo) {
            // participação de cameo conta proporcionalmente menos na descoberta de afinidade
            if (fatorPapel >= 0.6) {
                est.filmesPositivos++;
            }
            est.pesoPositivo += pesoPos * fatorPapel;
            for (Genre g : filme.getGenres()) {
                est.generosPositivos.merge(normalizar(g.getName()), pesoPos * fatorPapel, Double::sum);
            }
        } else {
            est.pesoNegativo += pesoNeg * fatorPapel;
        }
    }

    /** Bônus descoberto automaticamente pelo diário para um diretor (em [0, BONUS_DESCOBERTO_DIRETOR]). */
    public double bonusDescobertoDiretor(String nome) {
        if (nome == null) return 0.0;
        Estatistica est = diretores.get(normalizar(nome));
        return est == null ? 0.0 : BONUS_DESCOBERTO_DIRETOR * est.confiancaDescoberta();
    }

    /** Bônus descoberto automaticamente pelo diário para um ator (em [0, BONUS_DESCOBERTO_ATOR]). */
    public double bonusDescobertoAtor(String nome) {
        if (nome == null) return 0.0;
        Estatistica est = atores.get(normalizar(nome));
        return est == null ? 0.0 : BONUS_DESCOBERTO_ATOR * est.confiancaDescoberta();
    }

    /** Quantos filmes distintos positivos o usuário tem com este diretor no diário. */
    public int filmesPositivosDiretor(String nome) {
        if (nome == null) return 0;
        Estatistica est = diretores.get(normalizar(nome));
        return est == null ? 0 : est.filmesPositivos;
    }

    /** Quantos filmes distintos positivos (em papel relevante) o usuário tem com este ator no diário. */
    public int filmesPositivosAtor(String nome) {
        if (nome == null) return 0;
        Estatistica est = atores.get(normalizar(nome));
        return est == null ? 0 : est.filmesPositivos;
    }

    /** Quantos filmes distintos positivos o usuário tem neste gênero no diário. */
    public int filmesPositivosGenero(String nomeGenero) {
        if (nomeGenero == null) return 0;
        return filmesPositivosPorGenero.getOrDefault(normalizar(nomeGenero), 0);
    }

    /**
     * Calcula o multiplicador contextualizado para uma aresta de DIRETOR ou ATOR.
     * Nunca ultrapassa 1.35x (diretor) nem 1.25x (ator), preservando espaço para o restante do grafo.
     */
    public double multiplicador(ConnectionType tipo,
                                String nomePessoa,
                                Movie candidato,
                                boolean favoritoDeclarado) {
        if (nomePessoa == null || (tipo != ConnectionType.DIRECTOR && tipo != ConnectionType.ACTOR)) {
            return 1.0;
        }
        String chave = normalizar(nomePessoa);
        boolean isDiretor = tipo == ConnectionType.DIRECTOR;
        Estatistica est = (isDiretor ? diretores : atores).get(chave);

        double bonusDescoberto = est == null ? 0.0
                : (isDiretor ? BONUS_DESCOBERTO_DIRETOR : BONUS_DESCOBERTO_ATOR) * est.confiancaDescoberta();

        if (!favoritoDeclarado && bonusDescoberto <= 0.0) {
            return 1.0;
        }

        double bonusBruto;
        if (favoritoDeclarado) {
            double bonusDeclarado = isDiretor ? BONUS_DECLARADO_DIRETOR : BONUS_DECLARADO_ATOR;
            // Se o usuário já avaliou vários filmes dessa pessoa e não gostou da maioria, modera o bônus
            if (est != null && est.filmesAvaliados >= 2 && est.taxaAprovacao() < 0.5) {
                double piso = isDiretor ? 0.10 : 0.08;
                bonusDeclarado = Math.max(piso, bonusDeclarado * (0.4 + est.taxaAprovacao()));
            }
            double teto = isDiretor ? BONUS_MAX_DIRETOR : BONUS_MAX_ATOR;
            bonusBruto = Math.min(teto, bonusDeclarado + 0.5 * bonusDescoberto);
        } else {
            bonusBruto = bonusDescoberto;
        }

        // Para atores, o bônus respeita o peso do papel no filme candidato (cameo não recebe boost cheio)
        if (!isDiretor && candidato != null) {
            MovieCast participacao = candidato.findCastMember(nomePessoa);
            if (participacao != null) {
                double fatorPapel = switch (participacao.getRole()) {
                    case PROTAGONIST -> 1.0;
                    case SUPPORTING -> 0.75;
                    case CAMEO -> 0.40;
                };
                bonusBruto *= fatorPapel;
            }
        }

        double contexto = fatorContexto(candidato, est);
        return 1.0 + bonusBruto * contexto;
    }

    /**
     * Mede o quanto os gêneros do candidato combinam com o contexto em que o usuário costuma
     * gostar dessa pessoa (ou com o perfil geral de gêneros do diário). Sem dados de gênero,
     * permanece neutro (1.0).
     */
    private double fatorContexto(Movie candidato, Estatistica est) {
        if (candidato == null || candidato.getGenres().isEmpty()) return 1.0;

        Map<String, Double> referencia = (est != null && !est.generosPositivos.isEmpty())
                ? est.generosPositivos
                : generosDoUsuario;
        if (referencia.isEmpty()) return 1.0;

        double maxPesoRef = 0.0;
        for (double p : referencia.values()) {
            if (p > maxPesoRef) maxPesoRef = p;
        }
        if (maxPesoRef <= 0.0) return 1.0;

        double somaAlinhamento = 0.0;
        double melhorAlinhamento = 0.0;
        for (Genre g : candidato.getGenres()) {
            double alinhamento = referencia.getOrDefault(normalizar(g.getName()), 0.0) / maxPesoRef;
            somaAlinhamento += alinhamento;
            if (alinhamento > melhorAlinhamento) melhorAlinhamento = alinhamento;
        }
        double mediaAlinhamento = somaAlinhamento / candidato.getGenres().size();
        // Combina melhor gênero compatível (60%) com a média dos gêneros do filme (40%)
        double afinidadeGenero = 0.6 * melhorAlinhamento + 0.4 * mediaAlinhamento;
        return CONTEXTO_MINIMO + (1.0 - CONTEXTO_MINIMO) * Math.min(1.0, afinidadeGenero);
    }

    private static String normalizar(String s) {
        return s.trim().toLowerCase(Locale.ROOT);
    }
}
