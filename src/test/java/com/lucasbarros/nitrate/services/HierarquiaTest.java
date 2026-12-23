package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.CatalogoDeFranquias.Entrada;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

// onde fica cada conquista de franquia: relíquia, capítulo de universo ou nenhuma era (sem banco; o TMDB é de mentira)
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class HierarquiaTest {

    private static final CatalogoDeFranquias CATALOGO = CatalogoDeFranquias.padrao();
    private static final long MCU = 9_000_000_001L;
    private static final long DCEU = 9_000_000_003L;
    private static final long INVOCACAO = 9_000_000_012L;

    @Mock private TmdbClient tmdbClient;
    @InjectMocks private FranchiseService franchiseService;

    // ---------- a estrutura do catálogo ----------

    @Test
    void sagasDentroDeUmUniversoSaoCapitulosDele() {
        assertEquals("mcu", universoPelaEstrutura("homem-aranha-mcu"));
        assertEquals("mcu", universoPelaEstrutura("hulk-mcu"));
        assertEquals("dceu", universoPelaEstrutura("batman-dceu"));
        assertEquals("dceu", universoPelaEstrutura("superman-dceu"));
    }

    @Test
    void sagasDeUmaFranquiaComumContinuamReliquias() {
        // Raimi, Nolan, Batman de 1989 e Superman de 1978: identidade própria, fora de universo
        for (String saga : List.of("homem-aranha-trilogia-raimi", "o-cavaleiro-das-trevas", "batman-1989", "superman-1978",
                "o-espetacular-homem-aranha", "aranhaverso", "coringa-todd-phillips")) {
            assertNull(universoPelaEstrutura(saga), saga);
            assertTrue(Hierarquia.universosEmQueAparece(CATALOGO, entrada(saga)).isEmpty(), saga);
        }
    }

    @Test
    void oUniversoNaoEhCapituloDeNinguem() {
        for (String universo : List.of("mcu", "dceu", "dcu", "invocacao-do-mal")) {
            assertNull(universoPelaEstrutura(universo), universo);
            assertTrue(Hierarquia.universosEmQueAparece(CATALOGO, entrada(universo)).isEmpty(), universo);
        }
    }

    @Test
    void soQuemApareceNumUniversoTemASobreposicaoMedida() {
        // a regra dos 50% não vale para qualquer franquia: só para as que o catálogo diz que aparecem num universo
        assertEquals(List.of("mcu"), slugs(Hierarquia.universosEmQueAparece(CATALOGO, entrada("hulk"))));
        assertEquals(List.of("mcu"), slugs(Hierarquia.universosEmQueAparece(CATALOGO, entrada("homem-aranha"))));
        assertEquals(List.of("mcu"), slugs(Hierarquia.universosEmQueAparece(CATALOGO, entrada("x-men"))));
        assertEquals(List.of("dceu", "dcu"), slugs(Hierarquia.universosEmQueAparece(CATALOGO, entrada("superman"))));
        for (String franquia : List.of("star-wars", "james-bond", "harry-potter", "toy-story", "rocky")) {
            assertTrue(Hierarquia.universosEmQueAparece(CATALOGO, entrada(franquia)).isEmpty(), franquia);
        }
        // a saga que já é capítulo pela estrutura não passa pela conta
        assertTrue(Hierarquia.universosEmQueAparece(CATALOGO, entrada("hulk-mcu")).isEmpty());
    }

    @Test
    void asPartesDeUmUniversoSaoCapitulosAsDeUmaFranquiaNao() {
        assertTrue(Hierarquia.universoDasPartes(entrada("mcu")).isPresent());
        assertTrue(Hierarquia.universoDasPartes(entrada("invocacao-do-mal")).isPresent());
        for (String franquia : List.of("harry-potter", "o-senhor-dos-aneis", "rocky", "x-men", "meu-malvado-favorito", "godzilla")) {
            assertFalse(Hierarquia.universoDasPartes(entrada(franquia)).isPresent(), franquia);
        }
    }

    @Test
    void erasSoNaFranquiaSemSubdivisao() {
        assertTrue(Hierarquia.erasValem(CATALOGO, entrada("james-bond")));
        assertTrue(Hierarquia.erasValem(CATALOGO, entrada("toy-story")));
        // com sagas (Maguire seria a trilogia de Raimi), com partes, saga ou universo: não
        for (String franquia : List.of("homem-aranha", "batman", "superman", "coringa", "hulk", "harry-potter", "x-men",
                "homem-aranha-mcu", "hulk-mcu", "o-cavaleiro-das-trevas", "mcu", "invocacao-do-mal")) {
            assertFalse(Hierarquia.erasValem(CATALOGO, entrada(franquia)), franquia);
        }
    }

    @Test
    void invocacaoDoMalEhUmUniversoComTresPartesESemAChorona() {
        Entrada universo = entrada("invocacao-do-mal");
        assertEquals(CatalogoDeFranquias.Tipo.UNIVERSO, universo.tipo());
        assertEquals(INVOCACAO, universo.principal());
        assertEquals(List.of("invocacao-do-mal-warren:313086", "annabelle:402074", "a-freira:968052"),
                universo.partes().stream().map(p -> p.slug() + ":" + p.chave()).toList());
        assertEquals("Invocação do Mal (Warren)", universo.partes().getFirst().nome());
        // A Maldição da Chorona (480414) fica de fora: a ligação com o universo não é a oficial
        assertTrue(CATALOGO.todas().stream().noneMatch(e -> e.todosOsFilmes().contains(480414L)));
    }

    // ---------- a sobreposição ----------

    @Test
    void maisDaMetadeAbsorveMetadeExataNao() {
        Set<Long> universo = Set.of(2L, 3L, 4L, 5L, 6L, 7L, 50L, 51L);
        assertTrue(Hierarquia.absorvida(Set.of(1L, 2L, 3L, 4L, 5L, 6L, 7L), universo));   // 6 de 7: o Hulk
        assertFalse(Hierarquia.absorvida(Set.of(2L, 3L, 90L, 91L), universo));             // 2 de 4: metade exata
        assertFalse(Hierarquia.absorvida(Set.of(2L, 80L, 81L, 82L, 83L), universo));       // 1 de 5
        assertFalse(Hierarquia.absorvida(Set.of(), universo));                             // sem filme lançado
        assertEquals(6.0 / 7, Hierarquia.sobreposicao(Set.of(1L, 2L, 3L, 4L, 5L, 6L, 7L), universo));
    }

    // ---------- a classificação, com os filmes do TMDB ----------

    @Test
    void capituloPelaChaveDasPartesEDasSagas() {
        // sem TMDB: a estrutura basta
        assertEquals(Optional.of(MCU), franchiseService.capituloDaChave(131296L));      // Thor
        assertEquals(Optional.of(MCU), franchiseService.capituloDaChave(131292L));      // Homem de Ferro
        assertEquals(Optional.of(MCU), franchiseService.capituloDaChave(531241L));      // Homem-Aranha (MCU)
        assertEquals(Optional.of(MCU), franchiseService.capituloDaChave(9_000_000_011L)); // Hulk (MCU)
        assertEquals(Optional.of(DCEU), franchiseService.capituloDaChave(9_000_000_008L)); // Batman (DCEU)
        assertEquals(Optional.of(INVOCACAO), franchiseService.capituloDaChave(313086L)); // Invocação do Mal (Warren)
        assertEquals(Optional.of(INVOCACAO), franchiseService.capituloDaChave(402074L)); // Annabelle
        assertTrue(franchiseService.capituloDaChave(MCU).isEmpty());                  // o próprio universo
        assertTrue(franchiseService.capituloDaChave(435259L).isEmpty());              // Animais Fantásticos: parte de franquia
        assertTrue(franchiseService.capituloDaChave(556L).isEmpty());                 // Raimi
        assertTrue(franchiseService.capituloDaChave(645L).isEmpty());                 // 007
        assertTrue(franchiseService.capituloDaChave(424242L).isEmpty());              // coleção fora do catálogo
    }

    @Test
    void hulkComSeisDeSeteNoMcuEhCapituloHomemAranhaNao() {
        tmdbCompleto();

        // o Hulk: o de 2003 e os seis do Hulk (MCU), que estão no MCU
        assertEquals(Optional.of(MCU), franchiseService.capituloDaChave(9_000_000_010L));
        // o Homem-Aranha: só a saga do MCU está nele; Raimi, Espetacular e Aranhaverso não
        assertTrue(franchiseService.capituloDaChave(9_000_000_004L).isEmpty());
        // o Quarteto: só o de 2025 é do MCU
        assertTrue(franchiseService.capituloDaChave(9744L).isEmpty());
    }

    @Test
    void tmdbIncompletoNaoClassifica() {
        // sem um dos filmes, a conta sairia pela metade: falha em vez de classificar errado
        tmdbCompleto();
        when(tmdbClient.buscarDetalhes(299534L)).thenReturn(null);

        assertThrows(IllegalStateException.class, () -> franchiseService.capituloDaChave(9_000_000_010L));
    }

    @Test
    void filmesAnunciadosNaoContam() {
        tmdbCompleto();
        // os seis do MCU ainda não estrearam: o Hulk fica só com o de 2003, fora do MCU
        for (long id : List.of(1724L, 24428L, 99861L, 284053L, 299536L, 299534L)) {
            when(tmdbClient.buscarDetalhes(id)).thenReturn(detalhe(id, "2999-01-01"));
        }

        assertTrue(franchiseService.capituloDaChave(9_000_000_010L).isEmpty());
    }

    @Test
    void erasPelaChaveDaFranquia() {
        assertTrue(franchiseService.erasValemNa(645L));                // 007
        assertFalse(franchiseService.erasValemNa(9_000_000_004L));     // Homem-Aranha, com sagas
        assertFalse(franchiseService.erasValemNa(9_000_000_010L));     // Hulk, com a saga do MCU
        assertTrue(franchiseService.erasValemNa(424242L));             // fora do catálogo
    }

    // cada coleção do TMDB com um filme (o id da coleção vezes dez) e cada avulso como ele mesmo, todos lançados
    private void tmdbCompleto() {
        when(tmdbClient.buscarColecao(anyLong())).thenAnswer(i -> {
            Long id = i.getArgument(0);
            TmdbCollectionDetailDTO colecao = new TmdbCollectionDetailDTO();
            colecao.setId(id);
            colecao.setName("Coleção " + id);
            TmdbCollectionDetailDTO.Part filme = new TmdbCollectionDetailDTO.Part();
            filme.setId(id * 10);
            filme.setTitle("Filme " + id * 10);
            filme.setReleaseDate("2010-01-01");
            colecao.setParts(new ArrayList<>(List.of(filme)));
            return colecao;
        });
        when(tmdbClient.buscarDetalhes(anyLong())).thenAnswer(i -> detalhe(i.getArgument(0), "2010-01-01"));
    }

    private static TmdbMovieDetailDTO detalhe(Long id, String estreia) {
        TmdbMovieDetailDTO detalhe = new TmdbMovieDetailDTO();
        detalhe.setId(id);
        detalhe.setTitle("Filme " + id);
        detalhe.setReleaseDate(estreia);
        return detalhe;
    }

    private static String universoPelaEstrutura(String slug) {
        return Hierarquia.universoPelaEstrutura(CATALOGO, entrada(slug)).map(Entrada::slug).orElse(null);
    }

    private static Entrada entrada(String slug) {
        Optional<Entrada> entrada = CATALOGO.porSlug(slug);
        return entrada.orElseThrow(() -> new AssertionError("sem a franquia " + slug));
    }

    private static List<String> slugs(List<Entrada> entradas) {
        return entradas.stream().map(Entrada::slug).toList();
    }
}
