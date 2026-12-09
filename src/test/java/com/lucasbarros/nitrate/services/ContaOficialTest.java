package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.FavoritePerson;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.FavoriteFilmRepository;
import com.lucasbarros.nitrate.repositories.FavoritePersonRepository;
import com.lucasbarros.nitrate.repositories.FollowRepository;
import com.lucasbarros.nitrate.services.exceptions.ForbiddenException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

// a conta oficial só publica listas: não segue ninguém, não escolhe favoritos, não registra nem guarda na watchlist (sem banco)
@ExtendWith(MockitoExtension.class)
class ContaOficialTest {

    @Mock private FollowRepository followRepository;
    @Mock private FavoriteFilmRepository favoriteFilmRepository;
    @Mock private FavoritePersonRepository favoritePersonRepository;
    @InjectMocks private SocialService socialService;
    @InjectMocks private FavoritePeopleService favoritePeopleService;
    @InjectMocks private ReviewService reviewService;
    @InjectMocks private SeriesDiaryService seriesDiaryService;
    @InjectMocks private WatchlistService watchlistService;
    @InjectMocks private LetterboxdImportService letterboxdImportService;

    private User nitrate;

    @BeforeEach
    void configura() {
        nitrate = new User(NitrateAccountService.NOME, NitrateAccountService.USERNAME, NitrateAccountService.EMAIL, "hash");
        nitrate.setId(1L);
    }

    @Test
    void naoSegueNinguem() {
        assertThrows(ForbiddenException.class, () -> socialService.seguir(nitrate, "ana"));
        verify(followRepository, never()).save(any());
    }

    @Test
    void naoTemFilmesFavoritos() {
        assertThrows(ForbiddenException.class, () -> socialService.definirFavoritos(nitrate, List.of(10L)));
        verifyNoInteractions(favoriteFilmRepository);
    }

    @Test
    void naoTemPessoasFavoritas() {
        assertThrows(ForbiddenException.class,
                () -> favoritePeopleService.definirFavoritos(nitrate, FavoritePerson.Kind.ACTOR, List.of(10L)));
        verifyNoInteractions(favoritePersonRepository);
    }

    @Test
    void naoRegistraFilmesNemSeries() {
        assertThrows(ForbiddenException.class, () -> reviewService.criar(nitrate, null));
        assertThrows(ForbiddenException.class, () -> reviewService.aceitarColaboracao(nitrate, 1L, null));
        assertThrows(ForbiddenException.class, () -> seriesDiaryService.criar(nitrate, null));
        assertThrows(ForbiddenException.class, () -> seriesDiaryService.aceitarColaboracao(nitrate, 1L, null));
        assertThrows(ForbiddenException.class, () -> letterboxdImportService.importarLote(nitrate, List.of()));
    }

    @Test
    void naoTemWatchlist() {
        assertThrows(ForbiddenException.class, () -> watchlistService.adicionar(nitrate, 10L));
        assertThrows(ForbiddenException.class, () -> seriesDiaryService.adicionarNaWatchlist(nitrate, 10L));
    }
}
