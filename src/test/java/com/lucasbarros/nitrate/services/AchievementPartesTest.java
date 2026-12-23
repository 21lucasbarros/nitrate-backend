package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.FranchiseProgressDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.RevokedAchievementRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// as partes de uma franquia (Animais Fantásticos em Harry Potter) valem a relíquia própria, sem precisar
// completar a franquia toda; as de um universo (Homem de Ferro no MCU) e as franquias dentro dele valem
// capítulo, sem aviso (ver Hierarquia). Sem banco nem TMDB
@ExtendWith(MockitoExtension.class)
class AchievementPartesTest {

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
    void osTresDoHomemDeFerroValemOCapituloDeleNoMcuSemAviso() {
        // o MCU (universo: as partes contam nele) com a trilogia do Homem de Ferro e dois do Thor
        List<TmdbCollectionDetailDTO.Part> homemDeFerro = List.of(filme(1726, "2008-04-30"), filme(10138, "2010-04-28"), filme(68721, "2013-04-18"));
        List<TmdbCollectionDetailDTO.Part> thor = List.of(filme(10195, "2011-04-21"), filme(76338, "2013-10-30"));
        List<TmdbCollectionDetailDTO.Part> todos = new ArrayList<>(homemDeFerro);
        todos.addAll(thor);
        FranchiseService.Saga saga = saga("mcu", 9_000_000_001L, todos, ids(todos), List.of(
                new FranchiseService.ParteDaSaga("homem-de-ferro", 131292L, "Homem de Ferro", "/hf.jpg", homemDeFerro),
                new FranchiseService.ParteDaSaga("thor", 131296L, "Thor", "/thor.jpg", thor)));
        when(franchiseService.chaveDoUniverso(saga)).thenReturn(Optional.of(9_000_000_001L));
        assistiu(1726L, 10138L, 68721L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "homem-de-ferro");

        // o MCU fica em 3 de 5, sem relíquia; o Homem de Ferro, completo, vale o capítulo dele; o Thor, não
        assertEquals(3, progresso.watched());
        assertEquals(5, progresso.total());
        assertNull(progresso.achievement());
        FranchiseProgressDTO.Part ferro = progresso.parts().getFirst();
        assertEquals("homem-de-ferro", ferro.slug());
        assertEquals("Homem de Ferro", ferro.name());
        assertTrue(ferro.chapter());
        assertEquals(3, ferro.watched());
        assertEquals(3, ferro.total());
        assertNotNull(ferro.achievement());
        assertEquals("CHAPTER", ferro.achievement().level());
        assertNull(progresso.parts().get(1).achievement());

        // guardado com a data, como capítulo do MCU, e sem aviso no sino
        UserAchievement capitulo = salva();
        assertEquals(UserAchievement.FRANQUIA_COMPLETA, capitulo.getType());
        assertEquals(131292L, capitulo.getPersonTmdbId());
        assertEquals("Homem de Ferro", capitulo.getPersonName());
        assertEquals(9_000_000_001L, capitulo.getChapterOf());
        assertNotNull(capitulo.getAchievedAt());
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void universoCompletoValeARelicaComAviso() {
        List<TmdbCollectionDetailDTO.Part> homemDeFerro = List.of(filme(1726, "2008-04-30"), filme(10138, "2010-04-28"));
        List<TmdbCollectionDetailDTO.Part> avulsos = List.of(filme(1771, "2011-07-22"));
        List<TmdbCollectionDetailDTO.Part> todos = new ArrayList<>(homemDeFerro);
        todos.addAll(avulsos);
        FranchiseService.Saga saga = saga("mcu", 9_000_000_001L, todos, ids(todos), List.of(
                new FranchiseService.ParteDaSaga("homem-de-ferro", 131292L, "Homem de Ferro", "/hf.jpg", homemDeFerro)));
        when(franchiseService.chaveDoUniverso(saga)).thenReturn(Optional.of(9_000_000_001L));
        assistiu(1726L, 10138L, 1771L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "mcu");

        // a relíquia do universo, com aviso; o capítulo do Homem de Ferro, sem
        assertNotNull(progresso.achievement());
        assertNull(progresso.achievement().level());
        ArgumentCaptor<UserAchievement> salvas = ArgumentCaptor.forClass(UserAchievement.class);
        verify(achievementRepository, org.mockito.Mockito.times(2)).save(salvas.capture());
        UserAchievement universo = salvas.getAllValues().stream().filter(c -> c.getPersonTmdbId() == 9_000_000_001L).findFirst().orElseThrow();
        UserAchievement capitulo = salvas.getAllValues().stream().filter(c -> c.getPersonTmdbId() == 131292L).findFirst().orElseThrow();
        assertNull(universo.getChapterOf());
        assertEquals(9_000_000_001L, capitulo.getChapterOf());
        ArgumentCaptor<com.lucasbarros.nitrate.entities.Notification> aviso =
                ArgumentCaptor.forClass(com.lucasbarros.nitrate.entities.Notification.class);
        verify(notificationRepository).save(aviso.capture());
        assertEquals(9_000_000_001L, aviso.getValue().getAchievement().getPersonTmdbId());
    }

    @Test
    void franquiaAbsorvidaPeloUniversoViraCapituloSemAviso() {
        // o Hulk: a franquia completa, com seis dos sete filmes no MCU
        List<TmdbCollectionDetailDTO.Part> hulk = new ArrayList<>();
        for (int i = 0; i < 7; i++) hulk.add(filme(1927 + i, (2003 + i) + "-06-20"));
        FranchiseService.Saga saga = saga("hulk", 9_000_000_010L, hulk, ids(hulk), List.of());
        when(franchiseService.catalogada(any())).thenReturn(true);
        when(franchiseService.capituloDe(saga)).thenReturn(Optional.of(9_000_000_001L));
        assistiu(ids(hulk).toArray(Long[]::new));

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "hulk");

        assertNotNull(progresso.achievement());
        assertEquals("CHAPTER", progresso.achievement().level());
        assertEquals(9_000_000_001L, salva().getChapterOf());
        assertEquals("mcu", progresso.chapterOf().slug());
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void semSaberSeEhCapituloNaoConcedeAgora() {
        // o TMDB falhou na conta da sobreposição: melhor esperar a próxima conferência do que errar o nível
        List<TmdbCollectionDetailDTO.Part> hulk = List.of(filme(1927, "2003-06-20"), filme(1724, "2008-06-12"), filme(24428, "2012-04-25"));
        FranchiseService.Saga saga = saga("hulk", 9_000_000_010L, hulk, ids(hulk), List.of());
        when(franchiseService.catalogada(any())).thenReturn(true);
        when(franchiseService.capituloDe(saga)).thenThrow(new IllegalStateException("Filmes incompletos no TMDB"));
        assistiu(1927L, 1724L, 24428L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "hulk");

        assertEquals(3, progresso.watched());
        assertNull(progresso.achievement());
        verify(achievementRepository, never()).save(any());
        verify(notificationRepository, never()).save(any());
    }

    @Test
    void oUniversoMostraOsOutrosCapitulos() {
        // na página do MCU, além das partes, as franquias dentro dele (o Hulk, com um filme de fora)
        List<TmdbCollectionDetailDTO.Part> mcu = List.of(filme(1724, "2008-06-12"), filme(24428, "2012-04-25"));
        FranchiseService.Saga saga = saga("mcu", 9_000_000_001L, mcu, ids(mcu), List.of());
        when(franchiseService.chaveDoUniverso(saga)).thenReturn(Optional.of(9_000_000_001L));
        List<TmdbCollectionDetailDTO.Part> hulk = List.of(filme(1927, "2003-06-20"), filme(1724, "2008-06-12"), filme(24428, "2012-04-25"));
        when(franchiseService.outrosCapitulos(saga)).thenReturn(List.of(
                new FranchiseService.ParteDaSaga("hulk", 9_000_000_010L, "Hulk", "/hulk.jpg", hulk)));
        assistiu(1927L, 1724L, 24428L);

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "mcu");

        FranchiseProgressDTO.Part capitulo = progresso.parts().getFirst();
        assertEquals("hulk", capitulo.slug());
        assertTrue(capitulo.chapter());
        assertEquals(3, capitulo.watched());
        assertEquals(3, capitulo.total());
        assertEquals("CHAPTER", capitulo.achievement().level());
    }

    @Test
    void harryPotterCompletoSemAnimaisFantasticos() {
        // na franquia (não universo) os filmes da parte não contam na relíquia dela
        List<TmdbCollectionDetailDTO.Part> harry = new ArrayList<>();
        for (int i = 0; i < 8; i++) harry.add(filme(670 + i, (2001 + i) + "-11-16"));
        List<TmdbCollectionDetailDTO.Part> animais = List.of(filme(259316, "2016-11-17"), filme(338952, "2018-11-14"), filme(338953, "2022-04-06"));
        List<TmdbCollectionDetailDTO.Part> todos = new ArrayList<>(harry);
        todos.addAll(animais);
        FranchiseService.Saga saga = saga("harry-potter", 1241L, todos, ids(harry), List.of(
                new FranchiseService.ParteDaSaga("animais-fantasticos", 435259L, "Animais Fantásticos", "/af.jpg", animais)));
        assistiu(ids(harry).toArray(Long[]::new));

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "harry-potter");

        assertEquals(8, progresso.watched());
        assertEquals(8, progresso.total());
        assertNotNull(progresso.achievement());
        assertEquals(1241L, salva().getPersonTmdbId());
        FranchiseProgressDTO.Part parte = progresso.parts().getFirst();
        assertEquals(0, parte.watched());
        assertEquals(3, parte.total());
        assertNull(parte.achievement());
        // fora de universo, a parte continua relíquia própria, e a franquia avisa no sino
        assertFalse(parte.chapter());
        verify(notificationRepository).save(any());
    }

    @Test
    void reliquiaRevogadaPeloAdminNaoVoltaSozinha() {
        List<TmdbCollectionDetailDTO.Part> homemDeFerro = List.of(filme(1726, "2008-04-30"), filme(10138, "2010-04-28"), filme(68721, "2013-04-18"));
        saga("mcu", 9_000_000_001L, homemDeFerro, ids(homemDeFerro), List.of(
                new FranchiseService.ParteDaSaga("homem-de-ferro", 131292L, "Homem de Ferro", "/hf.jpg", homemDeFerro)));
        assistiu(1726L, 10138L, 68721L);
        // o admin tirou só a do Homem de Ferro
        when(revokedRepository.existsByUserAndTypeAndPersonTmdbId(eq(ana), eq(UserAchievement.FRANQUIA_COMPLETA), any()))
                .thenAnswer(i -> Long.valueOf(131292L).equals(i.getArgument(2)));

        FranchiseProgressDTO progresso = service.progressoNaFranquia(ana, "mcu");

        // viu os três, mas o admin tirou a relíquia: o progresso continua, a relíquia não volta (a do MCU,
        // que não foi revogada, sim)
        assertEquals(3, progresso.parts().getFirst().watched());
        assertNull(progresso.parts().getFirst().achievement());
        assertEquals(9_000_000_001L, salva().getPersonTmdbId());
    }

    @Test
    void revogarBloqueiaAConquista() {
        UserAchievement conquista = new UserAchievement(ana, UserAchievement.ERA_COMPLETA, 11288L, "Robert Pattinson", null, 2);
        when(achievementRepository.findById(7L)).thenReturn(Optional.of(conquista));

        service.revogar(7L);

        ArgumentCaptor<com.lucasbarros.nitrate.entities.RevokedAchievement> bloqueio =
                ArgumentCaptor.forClass(com.lucasbarros.nitrate.entities.RevokedAchievement.class);
        verify(revokedRepository).save(bloqueio.capture());
        assertEquals(UserAchievement.ERA_COMPLETA, bloqueio.getValue().getType());
        assertEquals(11288L, bloqueio.getValue().getPersonTmdbId());
        verify(achievementRepository).delete(conquista);
    }

    private FranchiseService.Saga saga(String slug, long chave, List<TmdbCollectionDetailDTO.Part> filmes, Set<Long> nucleo,
                                       List<FranchiseService.ParteDaSaga> partes) {
        Franchise franquia = new Franchise(slug);
        franquia.setSlug(slug);
        franquia.setTmdbCollectionId(chave);
        TmdbCollectionDetailDTO colecao = new TmdbCollectionDetailDTO();
        colecao.setId(chave);
        colecao.setName(slug);
        FranchiseService.Saga saga = new FranchiseService.Saga(franquia, colecao, filmes, nucleo, partes);
        when(franchiseService.porSlug(any())).thenReturn(franquia);
        when(franchiseService.saga(franquia)).thenReturn(saga);
        // nem todo caso salva (o que não concede, por exemplo)
        lenient().when(achievementRepository.save(any(UserAchievement.class))).thenAnswer(i -> i.getArgument(0));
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

    private static TmdbCollectionDetailDTO.Part filme(long id, String estreia) {
        TmdbCollectionDetailDTO.Part filme = new TmdbCollectionDetailDTO.Part();
        filme.setId(id);
        filme.setTitle("Filme " + id);
        filme.setReleaseDate(estreia);
        return filme;
    }

    private static Set<Long> ids(List<TmdbCollectionDetailDTO.Part> filmes) {
        Set<Long> ids = new LinkedHashSet<>();
        filmes.forEach(f -> ids.add(f.getId()));
        return ids;
    }
}
