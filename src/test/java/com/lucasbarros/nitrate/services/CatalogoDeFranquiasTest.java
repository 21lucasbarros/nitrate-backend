package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Categoria;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Entrada;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Origem;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Relacao;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.RelacaoDeclarada;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Tipo;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Vinculo;
import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Vizinha;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogoDeFranquiasTest {

    private static final CatalogoDeFranquias CATALOGO = CatalogoDeFranquias.padrao();

    // ---------- o arquivo ----------

    @Test
    void arquivoCarregaSemDuplicadas() {
        // as 100 da lista de referência, sem as repetidas (Jogos Mortais, Rocky, Caça-Fantasmas,
        // Tomb Raider e Lara Croft), mais os universos, as sagas e Animais Fantásticos
        List<Entrada> todas = CATALOGO.todas();
        assertEquals(todas.size(), todas.stream().map(Entrada::slug).distinct().count());
        assertTrue(todas.size() >= 95, "catálogo com " + todas.size());
        assertEquals(1, todas.stream().filter(e -> e.nomeOriginal().equals("Saw")).count());
        assertEquals(1, todas.stream().filter(e -> e.nomeOriginal().equals("Ghostbusters")).count());
        assertEquals(1, todas.stream().filter(e -> e.nomeOriginal().equals("Tomb Raider")).count());
    }

    @Test
    void jurassicParkEJurassicWorldSaoUmaSo() {
        Entrada jurassic = CATALOGO.porSlug("jurassic-park").orElseThrow();
        assertEquals(List.of(328L), jurassic.colecoes());
        assertFalse(CATALOGO.todas().stream().anyMatch(e -> e.slug().contains("jurassic-world")));
    }

    @Test
    void procurandoNemoEDoryNaMesmaColecao() {
        assertEquals(List.of(137697L), CATALOGO.porSlug("procurando-nemo").orElseThrow().colecoes());
    }

    @Test
    void spinOffsViramPartesDaPrincipal() {
        // as derivadas não são franquias à parte: são partes da principal, cada uma com a relíquia própria
        assertEquals(Set.of("creed:rocky", "minions:meu-malvado-favorito", "annabelle:invocacao-do-mal",
                        "invocacao-do-mal-warren:invocacao-do-mal", "a-freira:invocacao-do-mal",
                        "deadpool:x-men", "wolverine:x-men", "animais-fantasticos:harry-potter", "o-hobbit:o-senhor-dos-aneis",
                        "king-kong:godzilla", "homem-de-ferro:mcu", "thor:mcu", "capitao-america:mcu", "vingadores:mcu"),
                CATALOGO.todas().stream().flatMap(e -> e.partes().stream().map(p -> p.slug() + ":" + e.slug()))
                        .collect(Collectors.toSet()));
        assertTrue(CATALOGO.todas().stream().flatMap(e -> e.relacoes().stream()).noneMatch(r -> r.tipo() == Relacao.DERIVADA_DE));
        for (String slug : List.of("creed", "minions", "annabelle", "deadpool", "animais-fantasticos", "o-hobbit", "king-kong")) {
            assertTrue(CATALOGO.porSlug(slug).isEmpty(), slug);
        }
        // a coleção da parte é da principal (o endereço antigo redireciona) e é a chave da relíquia dela
        Entrada harryPotter = CATALOGO.porSlug("harry-potter").orElseThrow();
        assertEquals("harry-potter", CATALOGO.porColecao(435259L).orElseThrow().slug());
        assertEquals(435259L, harryPotter.partes().getFirst().chave());
        assertEquals(List.of(1241L), harryPotter.colecoes());
        assertEquals(List.of(1241L, 435259L), harryPotter.todasAsColecoes());
        // na franquia as partes não contam na relíquia dela; no universo, contam
        assertFalse(harryPotter.partesContam());
        assertTrue(CATALOGO.porSlug("mcu").orElseThrow().partesContam());
        // King Kong vs. Godzilla: avulso da parte King Kong, e a franquia Godzilla o tem
        assertEquals(List.of("godzilla"), CATALOGO.comFilmeAvulso(399566L).stream().map(Entrada::slug).toList());
    }

    @Test
    void parteComEnderecoDeOutraNaoSobe() {
        Entrada a = entrada("a", "A", 1L);
        Entrada b = new Entrada("b", "B", "B", Tipo.FRANQUIA, Origem.ORIGINAL, Categoria.ACAO, null, null, "b", null, null, null,
                List.of(2L), null, null, List.of(new CatalogoDeFranquias.Parte("a", "A", List.of(3L), null)), null);
        assertInvalido("repete um endereço", a, b);
    }

    @Test
    void parteSemColecaoNaoSobe() {
        Entrada b = new Entrada("b", "B", "B", Tipo.FRANQUIA, Origem.ORIGINAL, Categoria.ACAO, null, null, "b", null, null, null,
                List.of(2L), null, null, List.of(new CatalogoDeFranquias.Parte("p", "P", null, List.of(5L))), null);
        assertInvalido("sem coleção", b);
    }

    @Test
    void mcuJuntaAsColecoesDosHerois() {
        Entrada mcu = CATALOGO.porSlug("mcu").orElseThrow();
        assertEquals(Tipo.UNIVERSO, mcu.tipo());
        // Homem de Ferro, Thor, Capitão América e Vingadores não são franquias à parte: as coleções são do
        // MCU (o endereço antigo redireciona) e a busca acha o MCU pelos nomes delas
        for (long colecao : List.of(131292L, 131296L, 131295L, 86311L)) {
            assertEquals("mcu", CATALOGO.porColecao(colecao).orElseThrow().slug());
        }
        assertEquals(List.of(131292L, 131296L, 131295L, 86311L), mcu.partes().stream().map(CatalogoDeFranquias.Parte::chave).toList());
        assertTrue(CATALOGO.porSlug("homem-de-ferro").isEmpty());
        assertTrue(mcu.nomesNaBusca().containsAll(List.of("Homem de Ferro", "Thor", "Capitão América", "Vingadores")));
        // à parte só as versões do MCU de personagens com outras continuidades (Homem-Aranha, Hulk)
        assertEquals(Set.of("homem-aranha-mcu", "hulk-mcu"), CATALOGO.filhas(mcu).stream().map(Entrada::slug).collect(Collectors.toSet()));
        // X-Men (com Deadpool), Quarteto Fantástico, Homem-Aranha e Hulk aparecem no MCU sem fazer parte dele
        assertEquals(Set.of("x-men", "quarteto-fantastico", "homem-aranha", "hulk"), CATALOGO.vizinhas(mcu).stream()
                .filter(v -> v.vinculo() == Vinculo.FEATURES).map(v -> v.franquia().slug()).collect(Collectors.toSet()));
    }

    @Test
    void batmanESupermanSeparadosDoDceu() {
        Entrada batman = CATALOGO.porSlug("batman").orElseThrow();
        assertEquals(Set.of("batman-1989", "o-cavaleiro-das-trevas", "the-batman", "batman-dceu"),
                CATALOGO.filhas(batman).stream().map(Entrada::slug).collect(Collectors.toSet()));
        // o Batman de Affleck é parte do Batman e do DCEU, como o Homem-Aranha de Holland no MCU
        assertEquals(Set.of("batman", "dceu"), CATALOGO.ancestrais(CATALOGO.porSlug("batman-dceu").orElseThrow()).stream()
                .map(Entrada::slug).collect(Collectors.toSet()));
        assertTrue(CATALOGO.vizinhas(batman).contains(new Vizinha(Vinculo.APPEARS_IN, CATALOGO.porSlug("dceu").orElseThrow())));
        // Batman não é parte do DCEU: os filmes de Nolan não entram nele
        assertTrue(CATALOGO.ancestrais(CATALOGO.porSlug("o-cavaleiro-das-trevas").orElseThrow()).stream()
                .noneMatch(e -> e.tipo() == Tipo.UNIVERSO));
    }

    @Test
    void versoesDoPersonagemSaoContinuidadesETrocaDeAtorNao() {
        // Superman: O Retorno continua os dois primeiros com Reeve: troca de ator na mesma saga
        assertTrue(CATALOGO.porSlug("superman-1978").orElseThrow().filmes().contains(1452L));
        assertEquals("superman-dceu", CATALOGO.porColecao(209131L).orElseThrow().slug());
        // o Hulk de Norton e o de Ruffalo são a mesma saga do MCU; o de Ang Lee fica na franquia
        Entrada hulkMcu = CATALOGO.porSlug("hulk-mcu").orElseThrow();
        assertTrue(hulkMcu.filmes().containsAll(List.of(1724L, 24428L)));
        assertFalse(hulkMcu.filmes().contains(1927L));
        // o personagem das eras: o da franquia, herdado pela saga
        assertEquals(List.of("Bruce Banner", "Hulk"), CATALOGO.personagem(hulkMcu));
        assertEquals(List.of("Joker", "Arthur Fleck"), CATALOGO.personagem(CATALOGO.porSlug("coringa-todd-phillips").orElseThrow()));
        assertTrue(CATALOGO.personagem(CATALOGO.porSlug("james-bond").orElseThrow()).isEmpty());
    }

    @Test
    void obrasCurtasComIdentidadeNoCatalogo() {
        for (String slug : List.of("kill-bill", "blade-runner", "tron", "duna", "de-volta-para-o-futuro", "o-poderoso-chefao", "mad-max")) {
            assertTrue(CATALOGO.porSlug(slug).isPresent(), slug);
        }
    }

    @Test
    void homemAranhaDoMcuSobeParaAsDuas() {
        Entrada mcu = CATALOGO.porSlug("homem-aranha-mcu").orElseThrow();
        assertEquals(Set.of("homem-aranha", "mcu"),
                CATALOGO.ancestrais(mcu).stream().map(Entrada::slug).collect(Collectors.toSet()));
    }

    @Test
    void colecaoJuntadaApontaParaAFranquia() {
        assertEquals("alien", CATALOGO.porColecao(135416L).orElseThrow().slug());
        assertEquals("x-men", CATALOGO.porColecao(453993L).orElseThrow().slug());
        assertEquals("dcu", CATALOGO.porColecao(1540907L).orElseThrow().slug());
        assertTrue(CATALOGO.porColecao(999_999_999L).isEmpty());
        assertTrue(CATALOGO.porColecao(null).isEmpty());
    }

    @Test
    void filmeAvulsoDaMaisEspecifica() {
        // Superman (2025) está na lista da franquia Superman e na do DCU: Superman não é parte do DCU,
        // então as duas têm a mesma profundidade e a ordem é a do arquivo
        assertEquals(List.of("dcu", "superman"), CATALOGO.comFilmeAvulso(1061474L).stream().map(Entrada::slug).sorted().toList());
        assertEquals(List.of("star-wars"), CATALOGO.comFilmeAvulso(330459L).stream().map(Entrada::slug).toList());
        assertTrue(CATALOGO.comFilmeAvulso(null).isEmpty());
    }

    // ---------- a validação ----------

    @Test
    void enderecoRepetidoNaoSobe() {
        assertInvalido("endereço repetido", entrada("a", "A", 1L), entrada("a", "B", 2L));
    }

    @Test
    void colecaoEmDuasFranquiasNaoSobe() {
        Entrada b = new Entrada("b", "B", "B", Tipo.FRANQUIA, Origem.ORIGINAL, Categoria.ACAO, null, null, "b", null, null, null,
                List.of(2L, 1L), null, null, null, null);
        assertInvalido("já é de", entrada("a", "A", 1L), b);
    }

    @Test
    void relacaoComQuemNaoExisteNaoSobe() {
        assertInvalido("quem não existe", comRelacao(entrada("a", "A", 1L), Relacao.PARTE_DE, "z"));
    }

    @Test
    void cicloDeParteDeNaoSobe() {
        assertInvalido("ciclo", comRelacao(entrada("a", "A", 1L), Relacao.PARTE_DE, "b"),
                comRelacao(entrada("b", "B", 2L), Relacao.PARTE_DE, "a"));
    }

    @Test
    void spinOffDeDuasOrigensNaoSobe() {
        Entrada a = entrada("a", "A", 1L);
        Entrada c = new Entrada("c", "C", "C", Tipo.FRANQUIA, Origem.ORIGINAL, Categoria.ACAO, null, null, "c", null, null, null,
                List.of(3L), null, null, null, List.of(new RelacaoDeclarada(Relacao.DERIVADA_DE, "a"), new RelacaoDeclarada(Relacao.DERIVADA_DE, "b")));
        assertInvalido("mais de uma", a, entrada("b", "B", 2L), c);
    }

    @Test
    void sagaSemFranquiaNaoSobe() {
        Entrada saga = new Entrada("s", "S", "S", Tipo.SAGA, Origem.ORIGINAL, Categoria.ACAO, null, null, "s", null, null, null,
                List.of(1L), null, null, null, null);
        assertInvalido("saga precisa", saga);
    }

    @Test
    void apareceSoEmUniverso() {
        assertInvalido("só aparece em universo", entrada("a", "A", 1L), comRelacao(entrada("b", "B", 2L), Relacao.APARECE_EM, "a"));
    }

    @Test
    void montadaSemFilmesNaoSobe() {
        Entrada vazia = new Entrada("v", "V", "V", Tipo.FRANQUIA, Origem.ORIGINAL, Categoria.ACAO, null, null, "v", null, null,
                9_000_000_099L, null, null, null, null, null);
        assertInvalido("sem filmes", vazia);
    }

    private static Entrada entrada(String slug, String nome, Long colecao) {
        return new Entrada(slug, nome, nome, Tipo.FRANQUIA, Origem.ORIGINAL, Categoria.ACAO, null, null, nome, null, null, null,
                List.of(colecao), null, null, null, null);
    }

    private static Entrada comRelacao(Entrada e, Relacao tipo, String alvo) {
        return new Entrada(e.slug(), e.nome(), e.nomeOriginal(), e.tipo(), e.origem(), e.categoria(), e.estudio(),
                e.generos(), e.descricao(), e.apelidos(), e.personagem(), e.id(), e.colecoes(), e.filmes(), e.series(), e.partes(), List.of(new RelacaoDeclarada(tipo, alvo)));
    }

    private static void assertInvalido(String trecho, Entrada... entradas) {
        IllegalStateException erro = assertThrows(IllegalStateException.class, () -> new CatalogoDeFranquias(List.of(entradas)));
        assertTrue(erro.getMessage().contains(trecho), erro.getMessage());
    }
}
