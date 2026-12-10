package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FranchiseServiceTest {

    @Test
    void tiraOColecaoDoNome() {
        assertEquals("Toy Story", FranchiseService.nomeDeExibicao("Toy Story: Coleção"));
        assertEquals("Duna", FranchiseService.nomeDeExibicao("Duna - Coleção"));
        assertEquals("O Senhor dos Anéis", FranchiseService.nomeDeExibicao("O Senhor dos Anéis: Coleção"));
        assertEquals("Alien", FranchiseService.nomeDeExibicao("Alien Collection"));
        assertEquals("Harry Potter", FranchiseService.nomeDeExibicao("Harry Potter (Coleção)"));
        assertEquals("Shrek", FranchiseService.nomeDeExibicao("Shrek Coleção"));
    }

    @Test
    void semColecaoNoNomeFicaIgual() {
        assertEquals("O Cavaleiro das Trevas", FranchiseService.nomeDeExibicao("O Cavaleiro das Trevas"));
        // "Coleção" no meio do nome não é o sufixo do TMDB
        assertEquals("Coleção Invisível", FranchiseService.nomeDeExibicao("Coleção Invisível"));
    }

    @Test
    void soColecaoNaoSome() {
        assertEquals("Coleção", FranchiseService.nomeDeExibicao("Coleção"));
    }

    @Test
    void enderecoSemAcentoNemColecao() {
        assertEquals("o-senhor-dos-aneis", FranchiseService.base(franquia(1L, "O Senhor dos Anéis: Coleção")));
        assertEquals("toy-story", FranchiseService.base(franquia(2L, "Toy Story: Coleção")));
        // sem letras latinas, usa o id
        assertEquals("franquia-3", FranchiseService.base(franquia(3L, "ゴジラ")));
    }

    @Test
    void serieComONomeDaFranquia() {
        assertTrue(FranchiseService.pertenceAFranquia("Duna: A Profecia", "Duna"));
        assertTrue(FranchiseService.pertenceAFranquia("Alien: Earth", "Alien"));
        assertTrue(FranchiseService.pertenceAFranquia("O Senhor dos Anéis: Os Anéis de Poder", "O Senhor dos Anéis"));
        // o TMDB escreve a franquia com "&" e a série com "e"
        assertTrue(FranchiseService.pertenceAFranquia("Velozes e Furiosos: Espiões do Asfalto", "Velozes & Furiosos"));
        assertTrue(FranchiseService.pertenceAFranquia("Star Wars - Visions", "Star Wars"));
        // um ano depois do nome, como nos filmes ("Blade Runner 2049")
        assertTrue(FranchiseService.pertenceAFranquia("Blade Runner 2099", "Blade Runner"));
    }

    @Test
    void serieComONomeIgualEOutraAdaptacao() {
        // a minissérie "Duna" de 2000 e a série "Harry Potter" da HBO não continuam os filmes
        assertFalse(FranchiseService.pertenceAFranquia("Duna", "Duna"));
        assertFalse(FranchiseService.pertenceAFranquia("Harry Potter", "Harry Potter"));
    }

    @Test
    void serieQueSoComecaParecido() {
        // os resultados soltos da busca: nomes que só contêm ou começam com a mesma palavra
        assertFalse(FranchiseService.pertenceAFranquia("Resident Alien", "Alien"));
        assertFalse(FranchiseService.pertenceAFranquia("Duna World News", "Duna"));
        assertFalse(FranchiseService.pertenceAFranquia("Filhos de Duna - O Império Arrakis", "Duna"));
        assertFalse(FranchiseService.pertenceAFranquia("Toy Story Treats", "Toy Story"));
        assertFalse(FranchiseService.pertenceAFranquia("Alienígenas do Passado", "Alien"));
        // número que não é ano: o anime "Alien 9" não tem nada a ver com a franquia
        assertFalse(FranchiseService.pertenceAFranquia("Alien 9", "Alien"));
    }

    @Test
    void colecoesJuntadasRespondemPelaPrincipal() {
        // Prometheus e Alien: Romulus entram em Alien
        assertEquals(8091L, FranchiseService.colecaoPrincipal(135416L));
        assertEquals(8091L, FranchiseService.colecaoPrincipal(1434946L));
        // a principal e as outras coleções não são juntadas a nada
        assertNull(FranchiseService.colecaoPrincipal(8091L));
        assertNull(FranchiseService.colecaoPrincipal(10L));
        assertNull(FranchiseService.colecaoPrincipal(null));
    }

    @Test
    void alienVsPredadorEntraEmPredador() {
        assertEquals(399L, FranchiseService.colecaoPrincipal(115762L));
    }

    @Test
    void colecaoJuntadaAUmaMontada() {
        // a coleção "Superman (DCU)" é o DCU; a do Homem de Aço é a principal da saga Superman (DCEU)
        assertEquals(9_000_000_002L, FranchiseService.colecaoPrincipal(1540907L));
        assertNull(FranchiseService.colecaoPrincipal(209131L));
        // Homem de Ferro e Vingadores são o MCU
        assertEquals(9_000_000_001L, FranchiseService.colecaoPrincipal(131292L));
        assertEquals(9_000_000_001L, FranchiseService.colecaoPrincipal(86311L));
    }

    @Test
    void filmeVaiParaAFranquiaMaisEspecifica() {
        // Homem-Aranha: De Volta ao Lar, da saga do Homem-Aranha no MCU, e não do MCU, que o lista como avulso
        assertEquals(531241L, FranchiseService.franquiaNoCatalogo(531241L, 315635L));
        // Homem de Ferro: a coleção dele foi juntada ao MCU
        assertEquals(9_000_000_001L, FranchiseService.franquiaNoCatalogo(131292L, 1726L));
        // Doutor Estranho: a coleção dele não é do catálogo, o MCU o lista
        assertEquals(9_000_000_001L, FranchiseService.franquiaNoCatalogo(1_000_000_000L, 284052L));
        // Godzilla vs. Kong: da coleção de Godzilla, mesmo listado em King Kong
        assertEquals(535313L, FranchiseService.franquiaNoCatalogo(1539140L, 399566L));
        // Superman (2025): a coleção dele foi juntada ao DCU
        assertEquals(9_000_000_002L, FranchiseService.franquiaNoCatalogo(1540907L, 1061474L));
        assertEquals(8091L, FranchiseService.franquiaNoCatalogo(8091L, 348L));
        assertNull(FranchiseService.franquiaNoCatalogo(null, 348L));
        assertNull(FranchiseService.franquiaNoCatalogo(null, null));
    }

    @Test
    void predadorNaOrdemDaCacada() {
        List<Long> predador = FranchiseService.cronologia(399L,
                Set.of(106L, 169L, 34851L, 346910L, 766507L, 1242898L, 395L, 440L), Set.of()).stream()
                .map(FranchiseService.NaHistoria::tmdbId).toList();
        assertEquals(List.of(766507L, 106L, 169L, 395L, 440L, 34851L, 346910L, 1242898L), predador);
    }

    @Test
    void velozesComTokyoDriftNoLugar() {
        List<Long> velozes = FranchiseService.cronologia(9485L,
                Set.of(9799L, 584L, 9615L, 13804L, 51497L, 82992L, 168259L, 337339L, 384018L, 385128L, 385687L, 755679L),
                Set.of()).stream().map(FranchiseService.NaHistoria::tmdbId).toList();
        assertEquals(List.of(9799L, 584L, 13804L, 51497L, 82992L, 9615L, 168259L, 337339L, 384018L, 385128L, 385687L, 755679L),
                velozes);
    }

    @Test
    void mcuComecaNoCapitaoAmericaECapitaMarvel() {
        Set<Long> filmes = Set.of(1726L, 1771L, 299537L, 299534L, 1003596L);
        List<FranchiseService.NaHistoria> mcu = FranchiseService.cronologia(9_000_000_001L, filmes, Set.of(84958L));
        assertEquals(List.of(1771L, 299537L, 1726L, 299534L, 84958L, 1003596L),
                mcu.stream().map(FranchiseService.NaHistoria::tmdbId).toList());
    }

    @Test
    void filmesAvulsosEntramNaSaga() {
        // Rogue One e Han Solo não têm coleção no TMDB: entram em Star Wars
        assertEquals(10L, FranchiseService.franquiaNoCatalogo(null, 330459L));
        assertEquals(10L, FranchiseService.franquiaNoCatalogo(null, 348350L));
        // Superman: O Retorno continua os de Christopher Reeve: na saga deles
        assertEquals(8537L, FranchiseService.franquiaNoCatalogo(null, 1452L));
        // Liga da Justiça: nas sagas do Batman e do Superman do DCEU, mais específicas que o DCEU
        assertEquals(9_000_000_008L, FranchiseService.franquiaNoCatalogo(null, 141052L));
    }

    @Test
    void rogueOneEHanSoloNaLinhaDoTempoDeStarWars() {
        // Han Solo entre o III e o IV, antes de Obi-Wan; Rogue One logo antes do IV
        List<Long> starWars = FranchiseService.cronologia(10L,
                Set.of(1893L, 1894L, 1895L, 348350L, 330459L, 11L, 1891L, 1892L), Set.of(92830L)).stream()
                .map(FranchiseService.NaHistoria::tmdbId).toList();
        assertEquals(List.of(1893L, 1894L, 1895L, 348350L, 92830L, 330459L, 11L, 1891L, 1892L), starWars);
    }

    @Test
    void cronologiaSoComOQueEstaNaPagina() {
        // Alien: Prometheus e Covenant antes, Alien: Earth (série) antes do primeiro filme, Romulus entre o 1 e o 2
        List<FranchiseService.NaHistoria> alien = FranchiseService.cronologia(8091L,
                Set.of(348L, 679L, 8077L, 8078L, 70981L, 126889L, 945961L), Set.of(157239L));
        assertEquals(List.of(70981L, 126889L, 157239L, 348L, 945961L, 679L, 8077L, 8078L),
                alien.stream().map(FranchiseService.NaHistoria::tmdbId).toList());
        assertTrue(alien.get(2).serie());
        assertFalse(alien.get(3).serie());
    }

    @Test
    void cronologiaSeparaFilmeDeSerieComOMesmoId() {
        // 348 é filme na cronologia de Alien: uma série com o mesmo id não entra
        assertEquals(List.of(), FranchiseService.cronologia(8091L, Set.of(), Set.of(348L)));
    }

    @Test
    void semCronologiaFicaVazia() {
        assertEquals(List.of(), FranchiseService.cronologia(10194L, Set.of(862L, 863L), Set.of()));
    }

    @Test
    void anunciadoEForaDaSerieNaoContamNaSaga() {
        TmdbCollectionDetailDTO.Part anunciado = filme(3L);
        anunciado.setReleaseDate(null);
        // Nunca Mais Outra Vez está na coleção do 007, mas fora da série oficial
        FranchiseService.Saga saga = saga(filme(1L), anunciado, filme(36670L));
        assertEquals(Set.of(1L), saga.lancados());
        assertEquals(Set.of(1L, 3L, 36670L), saga.tmdbIds());
    }

    @Test
    void nomeDaSagaVemDoCatalogoOuDaColecao() {
        TmdbCollectionDetailDTO colecao = new TmdbCollectionDetailDTO();
        colecao.setName("Velozes e Furiosos");
        assertEquals("Velozes e Furiosos", new FranchiseService.Saga(franquia(1L, "Velozes & Furiosos: Coleção"), colecao, List.of()).nome());
        // sem nome na coleção, o da linha, sem o "Coleção"
        assertEquals("Toy Story", new FranchiseService.Saga(franquia(2L, "Toy Story: Coleção"), new TmdbCollectionDetailDTO(), List.of()).nome());
    }

    @Test
    void relevanciaDiferenciaNomePrincipalDeApelido() {
        Franchise xmen = franquia(10L, "X-Men");
        xmen.setTmdbCollectionId(748L);
        Franchise bond = franquia(11L, "007");
        bond.setTmdbCollectionId(645L);

        assertEquals(Relevancia.EXATO, FranchiseService.relevancia("X-Men", xmen));
        assertEquals(Relevancia.EXATO, FranchiseService.relevancia("James Bond", bond));
        assertEquals(FranchiseService.LIMITE_APELIDO, FranchiseService.relevancia("Logan", xmen));
        assertTrue(FranchiseService.relevancia("Logan", xmen) < Relevancia.EXATO);
        assertTrue(FranchiseService.relevancia("Logan", xmen) >= Relevancia.MINIMA);
    }

    private static TmdbCollectionDetailDTO.Part filme(long tmdbId) {
        TmdbCollectionDetailDTO.Part filme = new TmdbCollectionDetailDTO.Part();
        filme.setId(tmdbId);
        filme.setReleaseDate("2020-01-01");
        return filme;
    }

    private static FranchiseService.Saga saga(TmdbCollectionDetailDTO.Part... filmes) {
        return new FranchiseService.Saga(franquia(1L, "Saga"), new TmdbCollectionDetailDTO(), List.of(filmes));
    }

    private static Franchise franquia(Long id, String nome) {
        Franchise f = new Franchise(nome);
        f.setId(id);
        return f;
    }
}
