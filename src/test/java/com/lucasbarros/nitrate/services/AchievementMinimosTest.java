package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.FranchiseProgressDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.RevokedAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserAchievementRepository;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// o tamanho mínimo de cada relíquia: coleção qualquer, obra do catálogo e era (sem banco nem TMDB)
@ExtendWith(MockitoExtension.class)
class AchievementMinimosTest {

    @Mock private UserAchievementRepository achievementRepository;
    @Mock private ReviewRepository reviewRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private RevokedAchievementRepository revokedRepository;
    @Mock private FranchiseService franchiseService;
    @InjectMocks private AchievementService service;

    private User ana;

    @BeforeEach
    void setUp() {
        ana = new User("Ana", "ana", "ana@x.com", "hash");
        ana.setId(1L);
    }

    @Test
    void duologiaQualquerDoTmdbNaoViraReliquia() {
        FranchiseService.Saga saga = saga(555L, List.of(filme(1), filme(2)), false);
        assistiu(1L, 2L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "duologia");

        assertEquals(2, progresso.watched());
        assertNull(progresso.achievement());
        verify(achievementRepository, never()).save(any());
        assertEquals(saga.lancados().size(), progresso.total());
    }

    @Test
    void obraDoCatalogoComDoisFilmesPedeOsDois() {
        // Kill Bill: os dois volumes são a obra inteira
        saga(2883L, List.of(filme(24), filme(393)), true);
        when(achievementRepository.save(any(UserAchievement.class))).thenAnswer(i -> i.getArgument(0));
        assistiu(24L, 393L);

        assertNotNull(service.progressoNaFranquia(ana, "kill-bill").achievement());
    }

    @Test
    void obraDoCatalogoPelaMetadeNaoVale() {
        saga(2883L, List.of(filme(24), filme(393)), true);
        assistiu(24L);

        assertNull(service.progressoNaFranquia(ana, "kill-bill").achievement());
        verify(achievementRepository, never()).save(any());
    }

    @Test
    void eraDeUmFilmeSoNaoViraReliquia() {
        // os atores do Batman numa franquia sem sagas (a do catálogo tem, e não vale eras: ver Hierarquia):
        // The Batman é o único lançado de Pattinson; Keaton tem dois
        List<TmdbCollectionDetailDTO.Part> filmes = List.of(filme(268), filme(364), filme(414906), filme(272), filme(155));
        FranchiseService.Saga saga = saga(9_000_000_005L, filmes, true);
        when(franchiseService.erasValem(saga)).thenReturn(true);
        Eras.Ator keaton = new Eras.Ator(2232L, "Michael Keaton", null, "Batman / Bruce Wayne");
        Eras.Ator pattinson = new Eras.Ator(11288L, "Robert Pattinson", null, "Bruce Wayne / The Batman");
        when(franchiseService.eras(saga)).thenReturn(List.of(
                new Eras.Era(keaton, List.of(268L, 364L)), new Eras.Era(pattinson, List.of(414906L))));
        when(achievementRepository.save(any(UserAchievement.class))).thenAnswer(i -> i.getArgument(0));
        assistiu(268L, 364L, 414906L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "batman");

        // a franquia não está completa; a era de Keaton sim; a de Pattinson, de um filme, não vale
        assertNull(progresso.achievement());
        assertEquals(1, progresso.eraAchievements().size());
        ArgumentCaptor<UserAchievement> salva = ArgumentCaptor.forClass(UserAchievement.class);
        verify(achievementRepository).save(salva.capture());
        assertEquals(UserAchievement.ERA_COMPLETA, salva.getValue().getType());
        assertEquals(2232L, salva.getValue().getPersonTmdbId());
        assertTrue(progresso.eraAchievements().stream().noneMatch(c -> Long.valueOf(11288L).equals(c.person().tmdbId())));
    }

    private FranchiseService.Saga saga(long chave, List<TmdbCollectionDetailDTO.Part> filmes, boolean doCatalogo) {
        Franchise franquia = new Franchise("f" + chave);
        franquia.setSlug("f" + chave);
        franquia.setTmdbCollectionId(chave);
        TmdbCollectionDetailDTO colecao = new TmdbCollectionDetailDTO();
        colecao.setId(chave);
        colecao.setName("F" + chave);
        FranchiseService.Saga saga = new FranchiseService.Saga(franquia, colecao, new ArrayList<>(filmes));
        when(franchiseService.porSlug(any())).thenReturn(franquia);
        when(franchiseService.saga(franquia)).thenReturn(saga);
        when(franchiseService.catalogada(franquia)).thenReturn(doCatalogo);
        return saga;
    }

    private void assistiu(Long... tmdbIds) {
        when(reviewRepository.findTmdbIdsAssistidos(eq(ana), anyCollection())).thenReturn(List.of(tmdbIds));
    }

    private static TmdbCollectionDetailDTO.Part filme(long id) {
        TmdbCollectionDetailDTO.Part filme = new TmdbCollectionDetailDTO.Part();
        filme.setId(id);
        filme.setTitle("Filme " + id);
        filme.setReleaseDate("2000-01-01");
        return filme;
    }
}
