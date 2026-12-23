package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.AchievementDTO;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.FranchiseRepository;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.RevokedAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// a aba Conquistas do perfil não depende do TMDB: o "6 de 9" do universo vem do total calculado na
// sincronização do catálogo, nunca da requisição (com o FranchiseService de verdade e o TMDB de mentira)
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PerfilSemTmdbTest {

    private static final long MCU = 9_000_000_001L;
    private static final long INVOCACAO = 9_000_000_012L;

    @Mock private UserAchievementRepository achievementRepository;
    @Mock private UserRepository userRepository;
    @Mock private ReviewRepository reviewRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private RevokedAchievementRepository revokedRepository;
    @Mock private FranchiseRepository franchiseRepository;
    @Mock private TmdbClient tmdbClient;
    @InjectMocks private AchievementService service;

    private final FranchiseService franchiseService = new FranchiseService();
    private User carol;
    private long ids = 100;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(franchiseService, "tmdbClient", tmdbClient);
        ReflectionTestUtils.setField(service, "franchiseService", franchiseService);
        carol = new User("Carol", "carol", "carol@x.com", "hash");
        carol.setId(1L);
        when(userRepository.findFirstByUsernameIgnoreCase("carol")).thenReturn(Optional.of(carol));
        when(userRepository.count()).thenReturn(10L);
        // o MCU em andamento (Thor e o Hulk, que só é capítulo pela sobreposição medida no TMDB) e o
        // universo Invocação do Mal completo, com o capítulo de Annabelle dentro
        List<UserAchievement> conquistas = List.of(
                capitulo(131296L, "Thor", MCU), capitulo(9_000_000_010L, "Hulk", MCU),
                reliquia(INVOCACAO, "Universo Invocação do Mal"), capitulo(402074L, "Annabelle", INVOCACAO));
        when(achievementRepository.findByUserOrderByAchievedAtDesc(carol)).thenReturn(conquistas);
        when(achievementRepository.findByUserAndHiddenFalseOrderByAchievedAtDesc(carol)).thenReturn(conquistas);
    }

    @Test
    void comOCacheFrioOPerfilAbreSemChamarOTmdb() {
        // a dona e quem visita, logo depois da subida: nada calculado ainda
        List<AchievementDTO> daDona = service.doUsuario("carol", carol);
        List<AchievementDTO> deQuemVisita = service.doUsuario("carol", null);

        verifyNoInteractions(tmdbClient);
        for (List<AchievementDTO> lista : List.of(daDona, deQuemVisita)) {
            assertEquals(2, lista.size());
            assertNull(universo(lista, MCU).chaptersTotal());
            assertEquals(2, universo(lista, MCU).chapters().size());
            assertNull(universo(lista, INVOCACAO).chaptersTotal());
        }
    }

    @Test
    void oTotalVemDaSincronizacaoESobreviveAUmaFalhaDoTmdb() {
        tmdbCompleto();
        franchiseService.calcularTotaisDeCapitulos();
        Integer doMcu = franchiseService.totalDeCapitulosConhecido(MCU);
        assertNotNull(doMcu);
        // as três partes de Invocação do Mal: Warren, Annabelle e A Freira
        assertEquals(3, franchiseService.totalDeCapitulosConhecido(INVOCACAO));

        // o perfil usa o total sem perguntar de novo ao TMDB
        clearInvocations(tmdbClient);
        List<AchievementDTO> lista = service.doUsuario("carol", null);
        verifyNoInteractions(tmdbClient);
        assertEquals(doMcu, universo(lista, MCU).chaptersTotal());
        assertEquals(3, universo(lista, INVOCACAO).chaptersTotal());

        // a próxima sincronização, com os caches vencidos e o TMDB fora: fica o total de antes
        for (String cache : List.of("cacheUniverso", "cacheColecao", "cacheAvulso")) {
            ((Map<?, ?>) ReflectionTestUtils.getField(franchiseService, cache)).clear();
        }
        when(tmdbClient.buscarColecao(anyLong())).thenThrow(new IllegalStateException("TMDB fora"));
        when(tmdbClient.buscarDetalhes(anyLong())).thenThrow(new IllegalStateException("TMDB fora"));
        franchiseService.calcularTotaisDeCapitulos();

        assertEquals(doMcu, franchiseService.totalDeCapitulosConhecido(MCU));
        clearInvocations(tmdbClient);
        assertEquals(doMcu, universo(service.doUsuario("carol", null), MCU).chaptersTotal());
        verifyNoInteractions(tmdbClient);
    }

    private static AchievementDTO universo(List<AchievementDTO> lista, long chave) {
        return lista.stream().filter(a -> a.person().tmdbId() == chave).findFirst().orElseThrow();
    }

    private UserAchievement reliquia(long chave, String nome) {
        UserAchievement c = new UserAchievement(carol, UserAchievement.FRANQUIA_COMPLETA, chave, nome, null, 3);
        ReflectionTestUtils.setField(c, "id", ids++);
        ReflectionTestUtils.setField(c, "achievedAt", Instant.parse("2026-12-22T10:00:00Z").plusSeconds(ids));
        return c;
    }

    private UserAchievement capitulo(long chave, String nome, long universo) {
        UserAchievement c = reliquia(chave, nome);
        c.setChapterOf(universo);
        return c;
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
        when(tmdbClient.buscarDetalhes(anyLong())).thenAnswer(i -> {
            TmdbMovieDetailDTO detalhe = new TmdbMovieDetailDTO();
            detalhe.setId(i.getArgument(0));
            detalhe.setTitle("Filme " + i.getArgument(0));
            detalhe.setReleaseDate("2010-01-01");
            return detalhe;
        });
    }
}
