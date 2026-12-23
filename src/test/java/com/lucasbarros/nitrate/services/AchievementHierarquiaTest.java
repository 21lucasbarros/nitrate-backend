package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.AchievementDTO;
import com.lucasbarros.nitrate.dto.FranchiseProgressDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.entities.RevokedAchievement;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.FranchiseRepository;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.RevokedAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// as eras com a chave da franquia, os capítulos no perfil e a reclassificação das já concedidas (sem banco nem TMDB)
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AchievementHierarquiaTest {

    private static final long MCU = 9_000_000_001L;
    private static final long HOMEM_ARANHA = 9_000_000_004L;
    private static final long BOND = 645L;

    @Mock private UserAchievementRepository achievementRepository;
    @Mock private UserRepository userRepository;
    @Mock private ReviewRepository reviewRepository;
    @Mock private NotificationRepository notificationRepository;
    @Mock private RevokedAchievementRepository revokedRepository;
    @Mock private FranchiseService franchiseService;
    @Mock private FranchiseRepository franchiseRepository;
    @Mock private PlatformTransactionManager transactionManager;
    @InjectMocks private AchievementService service;

    private User ana;
    private long ids = 100;

    @BeforeEach
    void setUp() {
        ana = new User("Ana", "ana", "ana@x.com", "hash");
        ana.setId(1L);
        when(userRepository.findFirstByUsernameIgnoreCase("ana")).thenReturn(Optional.of(ana));
        when(userRepository.count()).thenReturn(10L);
        when(achievementRepository.save(any(UserAchievement.class))).thenAnswer(i -> i.getArgument(0));
    }

    // ---------- eras ----------

    @Test
    void oMesmoAtorPodeTerEraEmDuasFranquias() {
        // já tem a era de Pierce Brosnan noutra franquia: a do 007 é outra conquista
        Eras.Ator brosnan = new Eras.Ator(517L, "Pierce Brosnan", null, "James Bond");
        FranchiseService.Saga saga = saga(BOND, List.of(filme(710), filme(714)));
        when(franchiseService.erasValem(saga)).thenReturn(true);
        when(franchiseService.eras(saga)).thenReturn(List.of(new Eras.Era(brosnan, List.of(710L, 714L))));
        when(achievementRepository.findByUserAndTypeAndPersonTmdbId(ana, UserAchievement.ERA_COMPLETA, 517L))
                .thenReturn(Optional.of(UserAchievement.era(ana, 424242L, 517L, "Pierce Brosnan", null, 2)));
        assistiu(710L, 714L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "james-bond");

        assertEquals(1, progresso.eraAchievements().size());
        UserAchievement nova = salva();
        assertEquals(UserAchievement.ERA_COMPLETA, nova.getType());
        assertEquals(BOND, nova.getFranchiseTmdbId());
        verify(revokedRepository).eraBloqueada(ana, UserAchievement.ERA_COMPLETA, 517L, BOND);
    }

    @Test
    void semEraNaFranquiaDivididaEmSagas() {
        // o Homem-Aranha: a era de Holland seria a saga do MCU
        Eras.Ator holland = new Eras.Ator(1136406L, "Tom Holland", null, "Peter Parker");
        FranchiseService.Saga saga = saga(HOMEM_ARANHA, List.of(filme(315635), filme(429617)));
        when(franchiseService.eras(saga)).thenReturn(List.of(new Eras.Era(holland, List.of(315635L, 429617L))));
        assistiu(315635L, 429617L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "homem-aranha");

        assertTrue(progresso.eraAchievements().isEmpty());
        verify(franchiseService, never()).eras(any());
        verify(achievementRepository, never()).save(any());
    }

    @Test
    void revogarUmaEraGuardaAFranquia() {
        UserAchievement era = UserAchievement.era(ana, BOND, 8784L, "Daniel Craig", null, 5);
        when(achievementRepository.findById(7L)).thenReturn(Optional.of(era));

        service.revogar(7L);

        ArgumentCaptor<RevokedAchievement> bloqueio = ArgumentCaptor.forClass(RevokedAchievement.class);
        verify(revokedRepository).save(bloqueio.capture());
        assertEquals(8784L, bloqueio.getValue().getPersonTmdbId());
        assertEquals(BOND, bloqueio.getValue().getFranchiseTmdbId());
    }

    // ---------- o perfil ----------

    @Test
    void capitulosSemOUniversoCompletoViramUmCardEmAndamento() {
        UserAchievement thor = capitulo(131296L, "Thor", MCU, "2026-12-22T10:00:00Z");
        UserAchievement hulk = capitulo(9_000_000_010L, "Hulk", MCU, "2026-12-22T12:00:00Z");
        UserAchievement deadpool = reliquia(448150L, "Deadpool", "2026-12-22T11:00:00Z");
        UserAchievement holland = UserAchievement.era(ana, HOMEM_ARANHA, 1136406L, "Tom Holland", null, 4);
        ReflectionTestUtils.setField(holland, "retiredAt", Instant.parse("2026-12-23T00:00:00Z"));
        ReflectionTestUtils.setField(holland, "id", ids++);
        when(achievementRepository.findByUserOrderByAchievedAtDesc(ana)).thenReturn(List.of(hulk, deadpool, thor, holland));
        when(franchiseService.totalDeCapitulosConhecido(MCU)).thenReturn(9);

        List<AchievementDTO> lista = service.doUsuario("ana", ana);

        // o card do MCU (na posição do capítulo mais recente) e o Deadpool; a era arquivada não aparece
        assertEquals(2, lista.size());
        AchievementDTO mcu = lista.getFirst();
        assertEquals(Boolean.TRUE, mcu.inProgress());
        assertNull(mcu.id());
        assertEquals(MCU, mcu.person().tmdbId());
        assertEquals("mcu", mcu.person().slug());
        assertEquals(9, mcu.chaptersTotal());
        assertEquals(List.of("Hulk", "Thor"), mcu.chapters().stream().map(c -> c.person().name()).toList());
        assertEquals(Instant.parse("2026-12-22T12:00:00Z"), mcu.achievedAt());
        assertEquals("Deadpool", lista.get(1).person().name());
        // a raridade só das relíquias que aparecem sozinhas
        ArgumentCaptor<java.util.Collection<Long>> assuntos = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(achievementRepository).contarPorAssunto(anyCollection(), assuntos.capture());
        assertEquals(List.of(448150L), new ArrayList<>(assuntos.getValue()));
    }

    @Test
    void comOUniversoCompletoOsCapitulosVaoDentroDaRelicaDele() {
        UserAchievement thor = capitulo(131296L, "Thor", MCU, "2026-12-20T10:00:00Z");
        UserAchievement universo = reliquia(MCU, "Universo Cinematográfico Marvel", "2026-12-23T10:00:00Z");
        when(achievementRepository.findByUserAndHiddenFalseOrderByAchievedAtDesc(ana)).thenReturn(List.of(universo, thor));
        // ainda sem total calculado (a sincronização não terminou ou o TMDB falhou nela)
        when(franchiseService.totalDeCapitulosConhecido(MCU)).thenReturn(null);

        // quem visita
        List<AchievementDTO> lista = service.doUsuario("ana", null);
        verify(franchiseService, never()).totalDeCapitulos(any());

        assertEquals(1, lista.size());
        AchievementDTO mcu = lista.getFirst();
        assertNotNull(mcu.id());
        assertNull(mcu.inProgress());
        assertEquals(1, mcu.chapters().size());
        assertEquals("CHAPTER", mcu.chapters().getFirst().level());
        // sem total calculado, o total fica de fora e o perfil abre mesmo assim
        assertNull(mcu.chaptersTotal());
    }

    // ---------- a reclassificação ----------

    @Test
    void reclassificaSoOQueMudouEDeNovoNaoMudaNada() {
        UserAchievement thor = reliquia(131296L, "Thor", "2026-12-22T10:00:00Z");           // vira capítulo
        UserAchievement raimi = reliquia(556L, "Homem-Aranha", "2026-12-01T10:00:00Z");      // continua relíquia
        UserAchievement hulkMcu = capitulo(9_000_000_011L, "Hulk (MCU)", MCU, "2026-12-22T10:00:00Z"); // já certo
        UserAchievement holland = UserAchievement.era(ana, HOMEM_ARANHA, 1136406L, "Tom Holland", null, 4); // arquivada
        ReflectionTestUtils.setField(holland, "id", ids++);
        UserAchievement craig = UserAchievement.era(ana, BOND, 8784L, "Daniel Craig", null, 5); // continua
        ReflectionTestUtils.setField(craig, "id", ids++);
        when(achievementRepository.findByTypeIn(anyCollection())).thenReturn(List.of(thor, raimi, hulkMcu, holland, craig));
        when(franchiseService.capituloDaChave(131296L)).thenReturn(Optional.of(MCU));
        when(franchiseService.capituloDaChave(9_000_000_011L)).thenReturn(Optional.of(MCU));
        when(franchiseService.erasValemNa(HOMEM_ARANHA)).thenReturn(false);
        when(franchiseService.erasValemNa(BOND)).thenReturn(true);
        when(achievementRepository.reclassificar(anyLong(), any(), any())).thenReturn(1);

        assertEquals(2, service.reclassificar());

        verify(achievementRepository).reclassificar(eq(thor.getId()), eq(MCU), eq(null));
        ArgumentCaptor<Instant> arquivada = ArgumentCaptor.forClass(Instant.class);
        verify(achievementRepository).reclassificar(eq(holland.getId()), eq(null), arquivada.capture());
        assertNotNull(arquivada.getValue());
        verify(achievementRepository, never()).reclassificar(eq(raimi.getId()), any(), any());
        verify(achievementRepository, never()).reclassificar(eq(craig.getId()), any(), any());
        verify(transactionManager).commit(any());

        // com as duas já no nível novo, rodar de novo não muda nada (a data da arquivada fica a mesma)
        thor.setChapterOf(MCU);
        ReflectionTestUtils.setField(holland, "retiredAt", arquivada.getValue());
        assertEquals(0, service.reclassificar());
        verify(achievementRepository, org.mockito.Mockito.times(2)).reclassificar(anyLong(), any(), any());
        // a data de quando ganhou não muda
        assertEquals(Instant.parse("2026-12-22T10:00:00Z"), thor.getAchievedAt());
    }

    @Test
    void falhaAoClassificarNaoMudaNenhuma() {
        UserAchievement thor = reliquia(131296L, "Thor", "2026-12-22T10:00:00Z");
        UserAchievement hulk = reliquia(9_000_000_010L, "Hulk", "2026-12-22T10:00:00Z");
        when(achievementRepository.findByTypeIn(anyCollection())).thenReturn(List.of(thor, hulk));
        when(franchiseService.capituloDaChave(131296L)).thenReturn(Optional.of(MCU));
        when(franchiseService.capituloDaChave(9_000_000_010L)).thenThrow(new IllegalStateException("Filmes incompletos no TMDB"));

        assertEquals(0, service.reclassificar());

        verify(achievementRepository, never()).reclassificar(anyLong(), any(), any());
        verify(transactionManager, never()).getTransaction(any());
    }

    @Test
    void falhaNoMeioDaTransacaoDesfazTudo() {
        UserAchievement thor = reliquia(131296L, "Thor", "2026-12-22T10:00:00Z");
        UserAchievement ferro = reliquia(131292L, "Homem de Ferro", "2026-12-22T10:00:00Z");
        when(achievementRepository.findByTypeIn(anyCollection())).thenReturn(List.of(thor, ferro));
        when(franchiseService.capituloDaChave(anyLong())).thenReturn(Optional.of(MCU));
        // a segunda sumiu no meio (conta excluída)
        when(achievementRepository.reclassificar(eq(thor.getId()), any(), any())).thenReturn(1);
        when(achievementRepository.reclassificar(eq(ferro.getId()), any(), any())).thenReturn(0);

        assertThrows(IllegalStateException.class, () -> service.reclassificar());

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        // pelo evento da subida, a falha fica no log e não derruba nada
        service.depoisDoCatalogo(new FranchiseService.CatalogoSincronizado());
    }

    // ---------- apoio ----------

    private UserAchievement reliquia(long chave, String nome, String em) {
        UserAchievement c = new UserAchievement(ana, UserAchievement.FRANQUIA_COMPLETA, chave, nome, null, 3);
        ReflectionTestUtils.setField(c, "id", ids++);
        ReflectionTestUtils.setField(c, "achievedAt", Instant.parse(em));
        return c;
    }

    private UserAchievement capitulo(long chave, String nome, long universo, String em) {
        UserAchievement c = reliquia(chave, nome, em);
        c.setChapterOf(universo);
        return c;
    }

    private FranchiseService.Saga saga(long chave, List<TmdbCollectionDetailDTO.Part> filmes) {
        Franchise franquia = new Franchise("f" + chave);
        franquia.setSlug("f" + chave);
        franquia.setTmdbCollectionId(chave);
        TmdbCollectionDetailDTO colecao = new TmdbCollectionDetailDTO();
        colecao.setId(chave);
        colecao.setName("F" + chave);
        // com mais filmes que os vistos: a franquia não fica completa, só a era
        List<TmdbCollectionDetailDTO.Part> todos = new ArrayList<>(filmes);
        todos.add(filme(999_999));
        FranchiseService.Saga saga = new FranchiseService.Saga(franquia, colecao, todos);
        when(franchiseService.porSlug(any())).thenReturn(franquia);
        when(franchiseService.saga(franquia)).thenReturn(saga);
        return saga;
    }

    private void assistiu(Long... tmdbIds) {
        when(reviewRepository.findTmdbIdsAssistidos(eq(ana), anyCollection())).thenReturn(List.of(tmdbIds));
    }

    private UserAchievement salva() {
        ArgumentCaptor<UserAchievement> salva = ArgumentCaptor.forClass(UserAchievement.class);
        verify(achievementRepository).save(salva.capture());
        return salva.getValue();
    }

    private static TmdbCollectionDetailDTO.Part filme(long id) {
        TmdbCollectionDetailDTO.Part filme = new TmdbCollectionDetailDTO.Part();
        filme.setId(id);
        filme.setTitle("Filme " + id);
        filme.setReleaseDate("2000-01-01");
        return filme;
    }
}
