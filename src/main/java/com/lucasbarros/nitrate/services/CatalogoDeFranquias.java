package com.lucasbarros.nitrate.services;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.*;

/**
 * O catálogo das franquias conhecidas (resources/catalogo/franquias.json): nome, descrição, tipo,
 * origem, estúdio, gêneros, de onde vêm os filmes (coleções do TMDB e filmes avulsos) e as relações
 * entre elas. É a fonte da verdade, versionada com o código: na subida o FranchiseService garante uma
 * linha em tb_franchise para cada uma (o endereço, as conquistas e os filmes do banco apontam para
 * ela). Ano de início, último lançamento e número de filmes não ficam aqui: saem dos filmes, que
 * vêm do TMDB.
 *
 * Os filmes de uma franquia são os das suas coleções, os avulsos e os de todas as que são PARTE_DE
 * dela (o MCU tem os do Homem de Ferro; Homem-Aranha, os das quatro sagas). As outras relações só
 * ligam as páginas, sem misturar filmes.
 *
 * Carregado uma vez, e a subida falha se o arquivo estiver inconsistente (ver validar).
 */
public final class CatalogoDeFranquias {

    public enum Tipo {
        /** várias franquias numa mesma continuidade (MCU, DCEU) */
        UNIVERSO,
        /** propriedade com identidade própria, de uma saga só ou de várias */
        FRANQUIA,
        /** uma das histórias dentro de uma franquia (a trilogia de Nolan dentro de Batman) */
        SAGA
    }

    /** de onde a franquia veio: original do cinema ou adaptada de outra mídia */
    public enum Origem { ORIGINAL, LIVRO, QUADRINHOS, JOGO, BRINQUEDO, TV, MANGA_ANIME, ATRACAO, OUTRA }

    /** as seções do catálogo */
    public enum Categoria { FICCAO_FANTASIA, SUPER_HEROIS, ACAO, ANIMACAO, TERROR, DRAMA_COMEDIA }

    /**
     * Como está escrita no arquivo, sempre de quem declara para o alvo. PARTE_DE: os filmes dela
     * entram no alvo (Homem de Ferro → MCU). APARECE_EM: alguns filmes estão no universo, sem entrar
     * nele (Batman → DCEU). DERIVADA_DE: spin-off (Creed → Rocky). MESMO_UNIVERSO e CROSSOVER valem
     * nos dois sentidos.
     */
    public enum Relacao { PARTE_DE, APARECE_EM, DERIVADA_DE, MESMO_UNIVERSO, CROSSOVER }

    /** Como cada página mostra a relação, já do lado dela (o MCU "contém" o Homem de Ferro). */
    public enum Vinculo { PART_OF, CONTAINS, APPEARS_IN, FEATURES, SPIN_OFF_OF, HAS_SPIN_OFF, SAME_UNIVERSE, CROSSOVER }

    public record RelacaoDeclarada(Relacao tipo, String alvo) {}

    /**
     * Uma franquia do arquivo. `id`: o da franquia montada sem coleção no TMDB (ids sintéticos, fora
     * da faixa do TMDB); sem ele, é a primeira coleção. As outras coleções são juntadas a ela (o
     * endereço da franquia delas redireciona para esta).
     */
    public record Entrada(String slug, String nome, String nomeOriginal, Tipo tipo, Origem origem, Categoria categoria,
                          String estudio, List<String> generos, String descricao, Long id, List<Long> colecoes,
                          List<Long> filmes, List<Long> series, List<RelacaoDeclarada> relacoes) {
        public Entrada {
            generos = generos == null ? List.of() : List.copyOf(generos);
            colecoes = colecoes == null ? List.of() : List.copyOf(colecoes);
            filmes = filmes == null ? List.of() : List.copyOf(filmes);
            series = series == null ? List.of() : List.copyOf(series);
            relacoes = relacoes == null ? List.of() : List.copyOf(relacoes);
        }

        /** a chave na coluna tmdb_collection_id: o id sintético ou a primeira coleção */
        public Long principal() {
            return id != null ? id : colecoes.isEmpty() ? null : colecoes.getFirst();
        }

        /** montada à mão: sem coleção principal no TMDB (MCU, DCU, Batman...) */
        public boolean montada() {
            return id != null;
        }
    }

    /** uma relação vista de uma das pontas */
    public record Vizinha(Vinculo vinculo, Entrada franquia) {}

    private record Arquivo(List<Entrada> franquias) {}

    private static final String CAMINHO = "/catalogo/franquias.json";
    private static final CatalogoDeFranquias PADRAO = carregar();

    private final List<Entrada> entradas;
    private final Map<String, Entrada> porSlug = new HashMap<>();
    private final Map<Long, Entrada> porPrincipal = new HashMap<>();
    // toda coleção listada, a principal e as juntadas, aponta para a sua franquia
    private final Map<Long, Entrada> porColecao = new HashMap<>();
    private final Map<String, List<Vizinha>> vizinhas = new HashMap<>();

    CatalogoDeFranquias(List<Entrada> entradas) {
        this.entradas = List.copyOf(entradas);
        validar();
        for (Entrada e : this.entradas) {
            porSlug.put(e.slug(), e);
            porPrincipal.put(e.principal(), e);
            e.colecoes().forEach(c -> porColecao.put(c, e));
        }
        for (Entrada e : this.entradas) {
            for (RelacaoDeclarada r : e.relacoes()) {
                Entrada alvo = porSlug.get(r.alvo());
                switch (r.tipo()) {
                    case PARTE_DE -> ligar(e, Vinculo.PART_OF, alvo, Vinculo.CONTAINS);
                    case APARECE_EM -> ligar(e, Vinculo.APPEARS_IN, alvo, Vinculo.FEATURES);
                    case DERIVADA_DE -> ligar(e, Vinculo.SPIN_OFF_OF, alvo, Vinculo.HAS_SPIN_OFF);
                    case MESMO_UNIVERSO -> ligar(e, Vinculo.SAME_UNIVERSE, alvo, Vinculo.SAME_UNIVERSE);
                    case CROSSOVER -> ligar(e, Vinculo.CROSSOVER, alvo, Vinculo.CROSSOVER);
                }
            }
        }
    }

    private void ligar(Entrada de, Vinculo ida, Entrada para, Vinculo volta) {
        vizinhas.computeIfAbsent(de.slug(), s -> new ArrayList<>()).add(new Vizinha(ida, para));
        vizinhas.computeIfAbsent(para.slug(), s -> new ArrayList<>()).add(new Vizinha(volta, de));
    }

    /** o catálogo do arquivo */
    public static CatalogoDeFranquias padrao() {
        return PADRAO;
    }

    private static CatalogoDeFranquias carregar() {
        JsonMapper json = JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        try (InputStream in = CatalogoDeFranquias.class.getResourceAsStream(CAMINHO)) {
            if (in == null) throw new IllegalStateException("Catálogo de franquias não encontrado: " + CAMINHO);
            return new CatalogoDeFranquias(json.readValue(in, Arquivo.class).franquias());
        } catch (IOException e) {
            throw new IllegalStateException("Falha ao ler o catálogo de franquias", e);
        }
    }

    /**
     * O que impede o catálogo de subir: endereço, nome ou id repetidos, coleção em duas franquias,
     * franquia sem filmes, relação para quem não existe ou para si mesma, ciclo de PARTE_DE e spin-off
     * de mais de uma origem.
     */
    private void validar() {
        Set<String> slugs = new HashSet<>();
        Set<String> nomes = new HashSet<>();
        Set<Long> principais = new HashSet<>();
        Map<Long, String> colecoes = new HashMap<>();
        for (Entrada e : entradas) {
            String quem = "franquia " + e.slug();
            exigir(e.slug() != null && e.slug().matches("[a-z0-9]+(-[a-z0-9]+)*") && e.slug().length() <= 120, quem + ": endereço inválido");
            exigir(slugs.add(e.slug()), quem + ": endereço repetido");
            exigir(e.nome() != null && !e.nome().isBlank(), quem + ": sem nome");
            exigir(nomes.add(e.nome()), quem + ": nome repetido");
            exigir(e.tipo() != null && e.origem() != null && e.categoria() != null, quem + ": sem tipo, origem ou categoria");
            exigir(e.descricao() != null && !e.descricao().isBlank(), quem + ": sem descrição");
            exigir(e.principal() != null, quem + ": sem coleção nem id");
            exigir(principais.add(e.principal()), quem + ": id repetido " + e.principal());
            for (Long c : e.colecoes()) {
                String outra = colecoes.putIfAbsent(c, e.slug());
                exigir(outra == null, quem + ": a coleção " + c + " já é de " + outra);
            }
            exigir(new HashSet<>(e.filmes()).size() == e.filmes().size(), quem + ": filme repetido");
        }
        for (Long id : principais) {
            String dona = colecoes.get(id);
            boolean propria = entradas.stream().anyMatch(e -> id.equals(e.principal()) && e.slug().equals(dona));
            exigir(dona == null || propria, "o id " + id + " é sintético de uma franquia e coleção de " + dona);
        }

        Map<String, Entrada> indice = new HashMap<>();
        entradas.forEach(e -> indice.put(e.slug(), e));
        for (Entrada e : entradas) {
            long origens = 0;
            for (RelacaoDeclarada r : e.relacoes()) {
                String quem = "franquia " + e.slug();
                exigir(r.tipo() != null, quem + ": relação sem tipo");
                exigir(indice.containsKey(r.alvo()), quem + ": relação com quem não existe: " + r.alvo());
                exigir(!e.slug().equals(r.alvo()), quem + ": relação consigo mesma");
                if (r.tipo() == Relacao.DERIVADA_DE) origens++;
                if (r.tipo() == Relacao.APARECE_EM) exigir(indice.get(r.alvo()).tipo() == Tipo.UNIVERSO, quem + ": só aparece em universo");
            }
            exigir(origens <= 1, "franquia " + e.slug() + ": spin-off de mais de uma");
            exigir(e.tipo() != Tipo.SAGA || e.relacoes().stream().anyMatch(r -> r.tipo() == Relacao.PARTE_DE),
                    "franquia " + e.slug() + ": saga precisa ser PARTE_DE uma franquia");
        }
        // PARTE_DE sem ciclo: os filmes descem pela hierarquia
        for (Entrada e : entradas) {
            Deque<String> fila = new ArrayDeque<>(pais(e, indice));
            Set<String> vistos = new HashSet<>();
            while (!fila.isEmpty()) {
                String pai = fila.pop();
                exigir(!pai.equals(e.slug()), "franquia " + e.slug() + ": PARTE_DE em ciclo");
                if (vistos.add(pai)) fila.addAll(pais(indice.get(pai), indice));
            }
        }
        for (Entrada e : entradas) {
            boolean temFilhas = entradas.stream().anyMatch(o -> pais(o, indice).contains(e.slug()));
            exigir(!e.colecoes().isEmpty() || !e.filmes().isEmpty() || temFilhas, "franquia " + e.slug() + ": sem filmes");
        }
    }

    private static List<String> pais(Entrada e, Map<String, Entrada> indice) {
        return e.relacoes().stream().filter(r -> r.tipo() == Relacao.PARTE_DE).map(RelacaoDeclarada::alvo)
                .filter(indice::containsKey).toList();
    }

    private static void exigir(boolean condicao, String erro) {
        if (!condicao) throw new IllegalStateException("Catálogo de franquias inválido: " + erro);
    }

    public List<Entrada> todas() {
        return entradas;
    }

    public Optional<Entrada> porSlug(String slug) {
        return Optional.ofNullable(slug == null ? null : porSlug.get(slug));
    }

    /** pela chave da coluna tmdb_collection_id (o id sintético ou a coleção principal) */
    public Optional<Entrada> porPrincipal(Long id) {
        return Optional.ofNullable(id == null ? null : porPrincipal.get(id));
    }

    /** a franquia de uma coleção, principal ou juntada */
    public Optional<Entrada> porColecao(Long colecao) {
        return Optional.ofNullable(colecao == null ? null : porColecao.get(colecao));
    }

    /** as relações da franquia, vistas do lado dela */
    public List<Vizinha> vizinhas(Entrada franquia) {
        return vizinhas.getOrDefault(franquia.slug(), List.of());
    }

    /** as que são PARTE_DE esta, diretamente */
    public List<Entrada> filhas(Entrada franquia) {
        return vizinhas(franquia).stream().filter(v -> v.vinculo() == Vinculo.CONTAINS).map(Vizinha::franquia).toList();
    }

    /** as que contêm esta, subindo a hierarquia toda (Homem-Aranha (MCU) → Homem-Aranha e MCU) */
    public List<Entrada> ancestrais(Entrada franquia) {
        List<Entrada> achadas = new ArrayList<>();
        Deque<Entrada> fila = new ArrayDeque<>(List.of(franquia));
        while (!fila.isEmpty()) {
            for (Vizinha v : vizinhas(fila.pop())) {
                if (v.vinculo() == Vinculo.PART_OF && !achadas.contains(v.franquia())) {
                    achadas.add(v.franquia());
                    fila.add(v.franquia());
                }
            }
        }
        return achadas;
    }

    /** as franquias que listam o filme como avulso, da mais específica (sem filhas que também o listam) */
    public List<Entrada> comFilmeAvulso(Long tmdbId) {
        if (tmdbId == null) return List.of();
        return entradas.stream().filter(e -> e.filmes().contains(tmdbId))
                .sorted(Comparator.comparingInt((Entrada e) -> ancestrais(e).size()).reversed())
                .toList();
    }
}
