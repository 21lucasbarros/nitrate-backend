package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.FranchiseSummaryDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.repositories.FranchiseRepository;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FranchiseServiceSearchTest {

    @Mock private FranchiseRepository franchiseRepository;
    @Mock private TmdbClient tmdbClient;
    @InjectMocks private FranchiseService franchiseService;

    @Test
    void pesquisaOrdenaPorRelevanciaEColocaFranquiaAntesDeSaga() {
        Franchise batman = franquia(1L, "Batman", "batman", 9_000_000_005L);
        Franchise batman1989 = franquia(2L, "Batman (1989)", "batman-1989", 120794L);
        Franchise theBatman = franquia(3L, "The Batman", "the-batman", 948485L);
        when(franchiseRepository.buscarPorNome(anyString(), anyInt())).thenReturn(List.of(theBatman, batman1989, batman));
        when(franchiseRepository.findByTmdbCollectionIdIn(anyCollection())).thenReturn(List.of());

        List<FranchiseSummaryDTO> resultados = franchiseService.pesquisar("Batman", 20, null);

        assertEquals(List.of("batman", "batman-1989", "the-batman"),
                resultados.stream().map(FranchiseSummaryDTO::slug).toList());
    }

    @Test
    void pesquisaFiltraPorCategoria() {
        Franchise batman = franquia(1L, "Batman", "batman", 9_000_000_005L);
        Franchise alien = franquia(2L, "Alien", "alien", 8091L);
        when(franchiseRepository.buscarPorNome(anyString(), anyInt())).thenReturn(List.of(batman, alien));
        when(franchiseRepository.findByTmdbCollectionIdIn(anyCollection())).thenReturn(List.of());

        List<FranchiseSummaryDTO> herois = franchiseService.pesquisar("bat", 20, "SUPER_HEROIS");
        assertEquals(List.of("batman"), herois.stream().map(FranchiseSummaryDTO::slug).toList());

        List<FranchiseSummaryDTO> terror = franchiseService.pesquisar("bat", 20, "TERROR");
        assertTrue(terror.isEmpty());
    }

    @Test
    void categoriaInvalidaDevolveVazio() {
        assertTrue(franchiseService.pesquisar("batman", 20, "INEXISTENTE").isEmpty());
    }

    @Test
    void respeitaLimitePadraoEPersonalizado() {
        Franchise batman = franquia(1L, "Batman", "batman", 9_000_000_005L);
        Franchise batman1989 = franquia(2L, "Batman (1989)", "batman-1989", 120794L);
        Franchise theBatman = franquia(3L, "The Batman", "the-batman", 948485L);
        Franchise batmanDceu = franquia(4L, "Batman (DCEU)", "batman-dceu", 9_000_000_008L);
        when(franchiseRepository.buscarPorNome(anyString(), anyInt()))
                .thenReturn(List.of(batman, batman1989, theBatman, batmanDceu));
        when(franchiseRepository.findByTmdbCollectionIdIn(anyCollection())).thenReturn(List.of());

        assertEquals(3, franchiseService.pesquisar("batman").size());
        assertEquals(4, franchiseService.pesquisar("batman", 20, null).size());
        assertEquals(2, franchiseService.pesquisar("batman", 2, null).size());
    }

    @Test
    void achaPorNomeOriginalEApelidoSemAcento() {
        Franchise bond = franquia(5L, "007", "james-bond", 645L);
        Franchise mcu = franquia(6L, "Universo Cinematográfico Marvel", "mcu", 9_000_000_001L);
        when(franchiseRepository.buscarPorNome(anyString(), anyInt())).thenReturn(List.of());
        when(franchiseRepository.findByTmdbCollectionIdIn(anyCollection())).thenReturn(List.of(bond, mcu));

        List<FranchiseSummaryDTO> porOriginal = franchiseService.pesquisar("james bond", 10, null);
        assertEquals(List.of("james-bond"), porOriginal.stream().map(FranchiseSummaryDTO::slug).toList());

        List<FranchiseSummaryDTO> porApelido = franchiseService.pesquisar("capitao america", 10, null);
        assertEquals(List.of("mcu"), porApelido.stream().map(FranchiseSummaryDTO::slug).toList());
    }

    private static Franchise franquia(Long id, String nome, String slug, Long tmdbCollectionId) {
        Franchise f = new Franchise(nome);
        f.setId(id);
        f.setSlug(slug);
        f.setTmdbCollectionId(tmdbCollectionId);
        return f;
    }
}
