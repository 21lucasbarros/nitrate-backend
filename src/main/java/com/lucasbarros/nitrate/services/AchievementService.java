package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.dto.AchievementDTO;
import com.lucasbarros.nitrate.dto.AdminAchievementAwardDTO;
import com.lucasbarros.nitrate.dto.FranchiseProgressDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.repositories.FranchiseRepository;
import com.lucasbarros.nitrate.dto.MovieCreditsDTO;
import com.lucasbarros.nitrate.dto.PersonProgressDTO;
import com.lucasbarros.nitrate.dto.UserSummaryDTO;
import com.lucasbarros.nitrate.entities.Notification;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.RevokedAchievementRepository;
import com.lucasbarros.nitrate.entities.RevokedAchievement;
import com.lucasbarros.nitrate.repositories.SeriesReviewRepository;
import com.lucasbarros.nitrate.repositories.UserAchievementRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.services.exceptions.ForbiddenException;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonDetailDTO;
import com.lucasbarros.nitrate.config.SegundoPlano;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.context.event.EventListener;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.text.Normalizer;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Conquistas do perfil. A principal é a filmografia completa: ter visto todos os filmes já
 * lançados de um diretor ou ator (os mesmos que a página da pessoa mostra). Para os superfãs
 * escolhidos a dedo, completar a filmografia vale a conquista "Maior fã", com card especial. Ver
 * todos os filmes lançados de uma franquia (coleção do TMDB) vale a "Franquia completa", que o
 * perfil chama de relíquia; algumas franquias têm também uma relíquia secreta (ReliquiaSecreta).
 * Dentro de um universo, as partes e as franquias absorvidas por ele são capítulos, não relíquias
 * (ver Hierarquia). Confere ao abrir a página da pessoa ou da franquia e, em segundo plano, depois de registrar um
 * filme (a franquia dele, a direção e o elenco principal). O admin também pode conceder a "Maior
 * fã" à mão pelo painel.
 */
@Service
public class AchievementService {

    private static final Logger log = LoggerFactory.getLogger(AchievementService.class);

    // com um ou dois filmes lançados, "viu tudo" não diz nada
    public static final int MINIMO_FILMES = 5;
    /*
     * Relíquias: todas pedem ver todos os filmes já lançados do conjunto (a franquia, a parte, a
     * era); o mínimo é o tamanho do conjunto para valer uma. Uma coleção qualquer do TMDB precisa de
     * três: com dois filmes, qualquer duologia viraria relíquia. As do catálogo foram escolhidas a
     * dedo como obras com identidade própria, então duas bastam quando é tudo o que existe (Kill Bill,
     * Blade Runner, Duna): o que vale é ver a obra inteira. Uma era também precisa de dois filmes: com
     * um só (Lazenby, Kilmer, o Batman de Pattinson até a Parte II) não é a passagem de um ator.
     */
    public static final int MINIMO_FILMES_FRANQUIA = 3;
    public static final int MINIMO_FILMES_OBRA_DO_CATALOGO = 2;
    public static final int MINIMO_FILMES_ERA = 2;
    // depois de registrar um filme, quantos do elenco conferir (cada um é uma filmografia do TMDB)
    private static final int ELENCO_CONFERIDO = 5;
    // o dia de um registro sem data de quando viu (relíquias secretas que pedem o dia)
    private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");

    // superfãs (nome como no TMDB, sem acento e em minúsculas): completar a filmografia deles dá
    // a conquista "Maior fã" em vez da comum. Para incluir outro, basta acrescentar o nome aqui.
    private static final Set<String> SUPERFAS = Set.of("robert pattinson");

    @Autowired private UserAchievementRepository achievementRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private SeriesReviewRepository seriesReviewRepository;
    @Autowired private PersonService personService;
    @Autowired private PersonSlugService personSlugService;
    @Autowired private MovieService movieService;
    @Autowired private SegundoPlano segundoPlano;
    @Autowired private FranchiseService franchiseService;
    @Autowired private FranchiseRepository franchiseRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private RevokedAchievementRepository revokedRepository;
    @Autowired private PlatformTransactionManager transactionManager;

    // conferências esperando na fila, por conta: os filmes registrados desde que a da conta foi
    // agendada. No máximo uma por conta na fila; um registro novo só soma o filme a ela
    private final Map<Long, Set<Long>> conferenciasPendentes = new ConcurrentHashMap<>();
    private static final int FILMES_POR_CONFERENCIA_MAX = 20;
    // o painel de admin mostra só as conquistas mais recentes
    private static final int PAINEL_MAX = 200;

    /** página da pessoa: quanto você já viu e, se chegou a 100%, a conquista (criada aqui na hora) */
    public PersonProgressDTO progresso(User user, String ref) {
        return progresso(user, personService.resolver(ref));
    }

    private PersonProgressDTO progresso(User user, Long tmdbId) {
        PersonService.Filmografia filmografia = personService.filmografia(tmdbId);
        Set<Long> lancados = filmografia.lancados();
        // todos os filmes vistos marcam o pôster; na conta do progresso entram só os já lançados
        Set<Long> todos = filmografia.tmdbIds();
        Set<Long> assistidos = todos.isEmpty() ? Set.of() : new LinkedHashSet<>(reviewRepository.findTmdbIdsAssistidos(user, todos));
        int vistos = (int) lancados.stream().filter(assistidos::contains).count();

        // superfã: a filmografia completa vira "Maior fã" (e não a conquista comum)
        String tipo = ehSuperfa(filmografia.pessoa().getName())
                ? UserAchievement.MAIOR_FAN
                : UserAchievement.FILMOGRAFIA_COMPLETA;

        Optional<UserAchievement> conquista = achievementRepository
                .findByUserAndTypeAndPersonTmdbId(user, tipo, tmdbId);
        if (conquista.isEmpty() && lancados.size() >= MINIMO_FILMES && vistos == lancados.size() && !revogada(user, tipo, tmdbId)) {
            conquista = Optional.of(conceder(user, filmografia.pessoa(), lancados.size(), tipo));
            // quem já tinha a conquista comum dessa pessoa fica só com a de maior fã
            if (UserAchievement.MAIOR_FAN.equals(tipo)) {
                achievementRepository
                        .findByUserAndTypeAndPersonTmdbId(user, UserAchievement.FILMOGRAFIA_COMPLETA, tmdbId)
                        .ifPresent(achievementRepository::delete);
            }
        }
        TmdbPersonDetailDTO pessoa = filmografia.pessoa();
        String slug = personSlugService.slug(pessoa.getId(), pessoa.getName());
        return new PersonProgressDTO(vistos, lancados.size(), conquista.map(c -> new AchievementDTO(c, slug)).orElse(null),
                assistidos, seriesAssistidas(user, pessoa));
    }

    /** página da franquia: quanto você já viu e, se chegou a 100%, a conquista (criada aqui na hora) */
    public FranchiseProgressDTO progressoNaFranquia(User user, String slug) {
        return progressoNaFranquia(user, franchiseService.porSlug(slug));
    }

    private FranchiseProgressDTO progressoNaFranquia(User user, Franchise franquia) {
        FranchiseService.Saga saga = franchiseService.saga(franquia);
        Set<Long> lancados = saga.lancados();
        Set<Long> todos = saga.tmdbIds();
        Set<Long> assistidos = todos.isEmpty() ? Set.of() : new LinkedHashSet<>(reviewRepository.findTmdbIdsAssistidos(user, todos));
        int vistos = (int) lancados.stream().filter(assistidos::contains).count();

        Long colecao = saga.colecao().getId();
        Optional<UserAchievement> conquista = achievementRepository
                .findByUserAndTypeAndPersonTmdbId(user, UserAchievement.FRANQUIA_COMPLETA, colecao);
        int minimo = franchiseService.catalogada(saga.franquia()) ? MINIMO_FILMES_OBRA_DO_CATALOGO : MINIMO_FILMES_FRANQUIA;
        if (conquista.isEmpty() && lancados.size() >= minimo && vistos == lancados.size()
                && !revogada(user, UserAchievement.FRANQUIA_COMPLETA, colecao)) {
            conquista = concederNaFranquia(user, saga, lancados.size());
        }
        Optional<UserAchievement> secreta = reliquiaSecreta(user, saga, assistidos);
        // a franquia que se divide em sagas ou partes não tem relíquias de era (ver Hierarquia)
        List<UserAchievement> daEra = franchiseService.erasValem(saga) ? reliquiasDeEra(user, saga, assistidos) : List.of();
        List<AchievementDTO> eras = daEra.stream()
                .map(c -> new AchievementDTO(c, franquia.getSlug()))
                .toList();
        // num universo, as partes e as outras franquias dentro dele são capítulos
        Long universo = franchiseService.chaveDoUniverso(saga).orElse(null);
        List<FranchiseProgressDTO.Part> partes = new ArrayList<>();
        for (FranchiseService.ParteDaSaga parte : saga.partes()) partes.add(progressoNaParte(user, parte, assistidos, universo));
        if (universo != null) partes.addAll(outrosCapitulos(user, saga, universo));
        return new FranchiseProgressDTO(vistos, lancados.size(),
                conquista.map(c -> new AchievementDTO(c, franquia.getSlug())).orElse(null),
                secreta.map(c -> new AchievementDTO(c, franquia.getSlug())).orElse(null),
                eras, assistidos, seriesAssistidas(user, franquia), partes,
                conquista.map(UserAchievement::getChapterOf).flatMap(AchievementService::universo).orElse(null));
    }

    /**
     * A franquia completa: relíquia, ou capítulo se ela está dentro de um universo (ver Hierarquia), sem
     * aviso no sino. Se o TMDB falhou na conta da sobreposição, não concede agora (a próxima
     * conferência tenta de novo): melhor esperar do que conceder no nível errado.
     */
    private Optional<UserAchievement> concederNaFranquia(User user, FranchiseService.Saga saga, int filmes) {
        Long universo;
        try {
            universo = franchiseService.capituloDe(saga).orElse(null);
        } catch (Exception e) {
            log.warn("Falha ao saber se a franquia {} é capítulo de um universo: {}", saga.franquia().getSlug(), e.getMessage());
            return Optional.empty();
        }
        return Optional.of(concederReliquia(user, UserAchievement.FRANQUIA_COMPLETA, saga.colecao().getId(), saga.nome(),
                saga.colecao().getPosterPath(), filmes, universo));
    }

    /** o universo pelo endereço e pelo nome do catálogo */
    private static Optional<FranchiseProgressDTO.Universe> universo(Long chave) {
        return CatalogoDeFranquias.padrao().porPrincipal(chave).map(e -> new FranchiseProgressDTO.Universe(e.slug(), e.nome()));
    }

    /** os capítulos do universo que não são partes dele (Homem-Aranha (MCU), Hulk), com os filmes que você viu de cada um */
    private List<FranchiseProgressDTO.Part> outrosCapitulos(User user, FranchiseService.Saga saga, Long universo) {
        List<FranchiseService.ParteDaSaga> capitulos;
        try {
            capitulos = franchiseService.outrosCapitulos(saga);
        } catch (Exception e) {
            log.warn("Falha ao montar os capítulos do universo {}: {}", saga.franquia().getSlug(), e.getMessage());
            return List.of();
        }
        if (capitulos.isEmpty()) return List.of();
        // um capítulo pode ter filmes fora do universo (o Hulk de 2003)
        Set<Long> tmdbIds = new HashSet<>();
        capitulos.forEach(c -> tmdbIds.addAll(c.tmdbIds()));
        Set<Long> assistidos = new HashSet<>(reviewRepository.findTmdbIdsAssistidos(user, tmdbIds));
        return capitulos.stream().map(c -> progressoNaParte(user, c, assistidos, universo)).toList();
    }

    /**
     * Uma parte da franquia (Homem de Ferro no MCU, Creed em Rocky) vale a conquista própria com os
     * filmes dela, sem precisar completar a franquia toda. A chave é a coleção dela, a mesma de
     * quando era franquia à parte: quem já tinha continua com ela. Na parte de um universo (`universo`
     * preenchido), a conquista é capítulo dele; nas outras, relíquia.
     */
    private FranchiseProgressDTO.Part progressoNaParte(User user, FranchiseService.ParteDaSaga parte, Set<Long> assistidos,
                                                       Long universo) {
        Set<Long> lancados = parte.lancados();
        int vistos = (int) lancados.stream().filter(assistidos::contains).count();
        Optional<UserAchievement> conquista = achievementRepository
                .findByUserAndTypeAndPersonTmdbId(user, UserAchievement.FRANQUIA_COMPLETA, parte.chave());
        // a parte é do catálogo: obra escolhida a dedo
        if (conquista.isEmpty() && lancados.size() >= MINIMO_FILMES_OBRA_DO_CATALOGO && vistos == lancados.size()
                && !revogada(user, UserAchievement.FRANQUIA_COMPLETA, parte.chave())) {
            conquista = Optional.of(concederReliquia(user, UserAchievement.FRANQUIA_COMPLETA, parte.chave(),
                    parte.nome(), parte.posterPath(), lancados.size(), universo));
        }
        return new FranchiseProgressDTO.Part(parte.slug(), vistos, lancados.size(),
                conquista.map(c -> new AchievementDTO(c, parte.slug())).orElse(null), parte.nome(), universo != null);
    }

    /**
     * As eras da franquia que você completou (ver Eras): todos os filmes já lançados de um ator no
     * papel. A chave é o ator e a franquia: o mesmo ator pode ter era em mais de uma. A busca do elenco
     * pode falhar sem derrubar o resto do progresso.
     */
    private List<UserAchievement> reliquiasDeEra(User user, FranchiseService.Saga saga, Set<Long> assistidos) {
        List<Eras.Era> eras;
        try {
            eras = franchiseService.eras(saga);
        } catch (Exception e) {
            log.warn("Falha ao montar as eras da franquia {}: {}", saga.franquia().getSlug(), e.getMessage());
            return List.of();
        }
        Long colecao = saga.colecao().getId();
        Set<Long> lancados = saga.lancados();
        List<UserAchievement> conquistas = new ArrayList<>();
        for (Eras.Era era : eras) {
            Eras.Ator ator = era.ator();
            if (ator == null) continue;
            Optional<UserAchievement> conquista = achievementRepository
                    .findByUserAndTypeAndPersonTmdbIdAndFranchiseTmdbId(user, UserAchievement.ERA_COMPLETA, ator.tmdbId(), colecao);
            List<Long> daEra = era.filmes().stream().filter(lancados::contains).toList();
            if (conquista.isEmpty() && daEra.size() >= MINIMO_FILMES_ERA && assistidos.containsAll(daEra)
                    && !revokedRepository.eraBloqueada(user, UserAchievement.ERA_COMPLETA, ator.tmdbId(), colecao)) {
                try {
                    conquista = Optional.of(avisar(achievementRepository.save(UserAchievement.era(user, colecao, ator.tmdbId(),
                            ator.nome(), ator.fotoPath(), daEra.size()))));
                } catch (DataIntegrityViolationException e) {
                    // a conferência em segundo plano e a página chegaram juntas: fica a que entrou primeiro
                    conquista = achievementRepository.findByUserAndTypeAndPersonTmdbIdAndFranchiseTmdbId(
                            user, UserAchievement.ERA_COMPLETA, ator.tmdbId(), colecao);
                }
            }
            conquista.ifPresent(conquistas::add);
        }
        return conquistas;
    }

    /** a relíquia secreta da franquia, se ela tem uma: a que já foi conquistada ou, se cumpriu agora, a nova */
    private Optional<UserAchievement> reliquiaSecreta(User user, FranchiseService.Saga saga, Set<Long> assistidos) {
        Long colecao = saga.colecao().getId();
        Optional<ReliquiaSecreta> reliquia = ReliquiaSecreta.daColecao(colecao);
        if (reliquia.isEmpty()) return Optional.empty();
        Optional<UserAchievement> conquista = achievementRepository
                .findByUserAndTypeAndPersonTmdbId(user, UserAchievement.RELIQUIA_SECRETA, colecao);
        // sem nenhum filme visto não há o que conferir (e poupa a consulta dos registros)
        if (conquista.isPresent() || assistidos.isEmpty() || revogada(user, UserAchievement.RELIQUIA_SECRETA, colecao)) return conquista;

        List<Long> lancados = new ArrayList<>(saga.lancados());
        List<ReliquiaSecreta.Registro> registros = new ArrayList<>();
        for (Object[] linha : reviewRepository.findRegistros(user, assistidos)) {
            LocalDate dia = linha[2] != null ? (LocalDate) linha[2]
                    : linha[3] != null ? LocalDate.ofInstant((Instant) linha[3], FUSO) : null;
            registros.add(new ReliquiaSecreta.Registro((Long) linha[0], (Double) linha[1], dia, Boolean.TRUE.equals(linha[4])));
        }
        if (!reliquia.get().cumpre(lancados, registros)) return Optional.empty();
        return Optional.of(concederReliquia(user, UserAchievement.RELIQUIA_SECRETA, saga, reliquia.get().filmes(lancados)));
    }

    private UserAchievement concederReliquia(User user, String tipo, FranchiseService.Saga saga, int filmes) {
        return concederReliquia(user, tipo, saga.colecao().getId(), saga.nome(), saga.colecao().getPosterPath(), filmes, null);
    }

    /** `universo` preenchido: é capítulo dele, guardado com a data mas sem aviso no sino */
    private UserAchievement concederReliquia(User user, String tipo, Long colecao, String nome, String posterPath, int filmes,
                                             Long universo) {
        try {
            UserAchievement nova = new UserAchievement(user, tipo, colecao, nome, posterPath, filmes);
            nova.setChapterOf(universo);
            UserAchievement salva = achievementRepository.save(nova);
            return universo == null ? avisar(salva) : salva;
        } catch (DataIntegrityViolationException e) {
            // a conferência em segundo plano e a página chegaram juntas: fica a que entrou primeiro
            return achievementRepository.findByUserAndTypeAndPersonTmdbId(user, tipo, colecao).orElseThrow(() -> e);
        }
    }

    /** séries da franquia que você registrou; só marcam o pôster (a busca de séries pode falhar sem derrubar o resto) */
    private Set<Long> seriesAssistidas(User user, Franchise franquia) {
        try {
            Set<Long> tmdbIds = new HashSet<>();
            franchiseService.series(franquia).forEach(s -> tmdbIds.add(s.tmdbId()));
            return tmdbIds.isEmpty() ? Set.of() : new LinkedHashSet<>(seriesReviewRepository.findTmdbIdsAssistidos(user, tmdbIds));
        } catch (Exception e) {
            log.warn("Falha ao buscar as séries da franquia {}: {}", franquia.getSlug(), e.getMessage());
            return Set.of();
        }
    }

    /** séries do elenco que você registrou; não entram no progresso nem nas conquistas, só marcam o pôster */
    private Set<Long> seriesAssistidas(User user, TmdbPersonDetailDTO pessoa) {
        Set<Long> tmdbIds = new HashSet<>();
        pessoa.getTvCredits().getCast().forEach(c -> tmdbIds.add(c.getId()));
        return tmdbIds.isEmpty() ? Set.of() : new LinkedHashSet<>(seriesReviewRepository.findTmdbIdsAssistidos(user, tmdbIds));
    }

    private UserAchievement conceder(User user, TmdbPersonDetailDTO pessoa, int filmes, String tipo) {
        try {
            return avisar(achievementRepository.save(new UserAchievement(user, tipo,
                    pessoa.getId(), pessoa.getName(), pessoa.getProfilePath(), filmes)));
        } catch (DataIntegrityViolationException e) {
            // a conferência em segundo plano e a página chegaram juntas: fica a que entrou primeiro
            return achievementRepository
                    .findByUserAndTypeAndPersonTmdbId(user, tipo, pessoa.getId())
                    .orElseThrow(() -> e);
        }
    }

    /**
     * O aviso no sino de quem ganhou a conquista. Só depois de um save que entrou de fato (nunca no
     * catch da corrida entre a conferência e a página), para não avisar duas vezes.
     */
    private UserAchievement avisar(UserAchievement conquista) {
        notificationRepository.save(Notification.conquista(conquista));
        return conquista;
    }

    /** "Robert Pattinson" e "robert pattinson" contam igual */
    private static boolean ehSuperfa(String nome) {
        if (nome == null) return false;
        String limpo = Normalizer.normalize(nome, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .trim()
                .toLowerCase(Locale.ROOT);
        return SUPERFAS.contains(limpo);
    }

    /**
     * Depois de registrar um filme: confere, em segundo plano, a direção e o começo do elenco, que
     * é onde alguém costuma completar uma filmografia. Chamado depois do commit, para a review nova
     * contar. Se a conta já tem uma conferência na fila, o filme entra nela (cada uma consulta várias
     * filmografias no TMDB; uma por review, numa rajada, lotaria a fila).
     */
    public void conferirDepoisDoRegistro(Long userId, Long movieId) {
        boolean[] nova = {false};
        conferenciasPendentes.compute(userId, (id, filmes) -> {
            if (filmes == null) {
                filmes = new LinkedHashSet<>();
                nova[0] = true;
            }
            if (filmes.size() < FILMES_POR_CONFERENCIA_MAX) filmes.add(movieId);
            return filmes;
        });
        if (nova[0] && !segundoPlano.enviar(() -> conferirPendentes(userId), "conquistas da conta " + userId)) {
            conferenciasPendentes.remove(userId);
        }
    }

    private void conferirPendentes(Long userId) {
        // tira da fila antes de conferir: um registro feito durante a conferência agenda outra
        Set<Long> filmes = conferenciasPendentes.remove(userId);
        if (filmes == null) return;
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) return;
        for (Long movieId : filmes) conferir(user, movieId);
    }

    private void conferir(User user, Long movieId) {
        // a franquia do filme e as que a contêm no catálogo (Homem de Ferro → MCU)
        List<Franchise> franquias;
        try {
            franquias = franchiseService.todasDoFilme(movieId);
        } catch (Exception e) {
            log.warn("Falha ao buscar as franquias do filme {}: {}", movieId, e.getMessage());
            franquias = List.of();
        }
        for (Franchise franquia : franquias) {
            try {
                progressoNaFranquia(user, franquia);
            } catch (Exception e) {
                log.warn("Falha ao conferir a franquia {} do filme {}: {}", franquia.getSlug(), movieId, e.getMessage());
            }
        }
        try {
            MovieCreditsDTO creditos = movieService.creditos(movieId);
            Set<Long> pessoas = new LinkedHashSet<>();
            creditos.directors().forEach(p -> pessoas.add(p.tmdbId()));
            creditos.cast().stream().limit(ELENCO_CONFERIDO).forEach(p -> pessoas.add(p.tmdbId()));
            for (Long tmdbId : pessoas) {
                try {
                    progresso(user, tmdbId);
                } catch (Exception e) {
                    log.warn("Falha ao conferir a filmografia da pessoa {}: {}", tmdbId, e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Falha ao conferir conquistas depois do registro do filme {}: {}", movieId, e.getMessage());
        }
    }

    /**
     * aba Conquistas: a dona vê também as que tirou do perfil; quem visita, só as visíveis (e
     * nenhuma relíquia, se a conta tirou todas do perfil). As relíquias vêm com a raridade. Os
     * capítulos vão dentro da relíquia do universo; sem ela (universo ainda não completo), num card do
     * universo em andamento, na posição do capítulo mais recente. As eras arquivadas não aparecem.
     */
    @Transactional(readOnly = true)
    public List<AchievementDTO> doUsuario(String username, User quemVe) {
        User user = userRepository.findFirstByUsernameIgnoreCase(Objects.requireNonNullElse(username, "").trim())
                .orElseThrow(() -> new ResourceNotFoundException("Usuário não encontrado: " + username));
        boolean dona = quemVe != null && quemVe.getId().equals(user.getId());
        List<UserAchievement> conquistas = dona
                ? achievementRepository.findByUserOrderByAchievedAtDesc(user)
                : achievementRepository.findByUserAndHiddenFalseOrderByAchievedAtDesc(user);
        conquistas = conquistas.stream().filter(c -> c.getRetiredAt() == null).toList();
        if (!dona && user.isRelicsHidden()) {
            conquistas = conquistas.stream().filter(c -> !UserAchievement.ehReliquia(c.getType())).toList();
        }
        Map<Long, String> enderecos = enderecos(conquistas);
        // os capítulos de cada universo, do mais recente para o mais antigo (a ordem da consulta)
        Map<Long, List<AchievementDTO>> capitulos = new LinkedHashMap<>();
        for (UserAchievement c : conquistas) {
            if (c.getChapterOf() != null && CatalogoDeFranquias.padrao().porPrincipal(c.getChapterOf()).isPresent()) {
                capitulos.computeIfAbsent(c.getChapterOf(), u -> new ArrayList<>()).add(new AchievementDTO(c, enderecos.get(c.getId())));
            }
        }
        List<UserAchievement> principais = conquistas.stream().filter(c -> !capitulos.containsKey(c.getChapterOf())).toList();
        Map<String, Double> raridades = raridades(principais);
        List<AchievementDTO> lista = new ArrayList<>();
        for (UserAchievement c : principais) {
            AchievementDTO dto = new AchievementDTO(c, enderecos.get(c.getId())).comRaridade(raridades.get(chave(c)));
            List<AchievementDTO> doUniverso = UserAchievement.FRANQUIA_COMPLETA.equals(c.getType()) && c.getChapterOf() == null
                    ? capitulos.remove(c.getPersonTmdbId()) : null;
            lista.add(doUniverso == null ? dto : dto.comCapitulos(doUniverso, totalDeCapitulos(c.getPersonTmdbId())));
        }
        capitulos.forEach((universo, doUniverso) -> {
            CatalogoDeFranquias.Entrada entrada = CatalogoDeFranquias.padrao().porPrincipal(universo).orElseThrow();
            lista.add(AchievementDTO.emAndamento(universo, entrada.nome(), entrada.slug(), doUniverso, totalDeCapitulos(universo)));
        });
        // ordenação estável: as conquistas continuam na ordem da consulta; o card em andamento entra na do mais recente
        lista.sort(Comparator.comparing(AchievementDTO::achievedAt, Comparator.nullsLast(Comparator.reverseOrder())));
        return lista;
    }

    // o "6 de 9" do card do universo; nulo se o TMDB falhou (o card mostra só os capítulos fechados)
    private Integer totalDeCapitulos(Long universo) {
        try {
            return franchiseService.totalDeCapitulos(universo);
        } catch (Exception e) {
            log.warn("Falha ao contar os capítulos do universo {}: {}", universo, e.getMessage());
            return null;
        }
    }

    /** a porcentagem das contas que têm cada relíquia, pela chave tipo:coleção */
    private Map<String, Double> raridades(List<UserAchievement> conquistas) {
        Set<Long> colecoes = new HashSet<>();
        conquistas.stream().filter(c -> UserAchievement.ehReliquia(c.getType())).forEach(c -> colecoes.add(c.getPersonTmdbId()));
        if (colecoes.isEmpty()) return Map.of();
        long contas = Math.max(1, userRepository.count());
        Map<String, Double> raridades = new HashMap<>();
        // na de era o assunto é o ator: a raridade é por ator
        List<String> tipos = List.of(UserAchievement.FRANQUIA_COMPLETA, UserAchievement.RELIQUIA_SECRETA, UserAchievement.ERA_COMPLETA);
        for (Object[] linha : achievementRepository.contarPorAssunto(tipos, colecoes)) {
            raridades.put(linha[0] + ":" + linha[1], 100.0 * (Long) linha[2] / contas);
        }
        return raridades;
    }

    private static String chave(UserAchievement c) {
        return c.getType() + ":" + c.getPersonTmdbId();
    }

    /** tira todas as relíquias do perfil de uma vez (ou mostra de novo); as tiradas uma a uma continuam tiradas */
    @Transactional
    public boolean definirVisibilidadeDasReliquias(User eu, boolean ocultas) {
        // o principal do token é uma cópia desanexada: atualiza a linha do banco
        User salvo = userRepository.findById(eu.getId()).orElseThrow();
        salvo.setRelicsHidden(ocultas);
        return ocultas;
    }

    /**
     * O endereço do assunto de cada conquista, pelo id dela: o slug da pessoa ou o da franquia.
     * Contas do Nitrate ficam de fora (o link usa o @).
     */
    Map<Long, String> enderecos(List<UserAchievement> conquistas) {
        Map<Long, String> nomes = new HashMap<>();
        Set<Long> colecoes = new HashSet<>();
        for (UserAchievement c : conquistas) {
            if (c.getSubjectUsername() != null) continue;
            if (UserAchievement.ehReliquia(c.getType())) colecoes.add(c.colecao());
            else nomes.put(c.getPersonTmdbId(), c.getPersonName());
        }
        Map<Long, String> pessoas = nomes.isEmpty() ? Map.of() : personSlugService.slugs(nomes);
        Map<Long, String> franquias = new HashMap<>();
        if (!colecoes.isEmpty()) {
            franchiseRepository.findByTmdbCollectionIdIn(colecoes)
                    .forEach(f -> franquias.putIfAbsent(f.getTmdbCollectionId(), f.getSlug()));
        }
        Map<Long, String> enderecos = new HashMap<>();
        for (UserAchievement c : conquistas) {
            if (c.getSubjectUsername() != null) continue;
            String slug = UserAchievement.ehReliquia(c.getType())
                    ? franquias.get(c.colecao())
                    : pessoas.get(c.getPersonTmdbId());
            if (slug != null) enderecos.put(c.getId(), slug);
        }
        return enderecos;
    }

    /** painel: as últimas PAINEL_MAX conquistas concedidas, da mais recente para a mais antiga */
    @Transactional(readOnly = true)
    public List<AdminAchievementAwardDTO> todas() {
        List<UserAchievement> conquistas = achievementRepository
                .findAllByOrderByAchievedAtDescIdDesc(PageRequest.of(0, PAINEL_MAX));
        Map<Long, String> enderecos = enderecos(conquistas);
        return conquistas.stream()
                .map(c -> new AdminAchievementAwardDTO(new UserSummaryDTO(c.getUser()), new AchievementDTO(c, enderecos.get(c.getId()))))
                .toList();
    }

    /** painel: concede a "Maior fã" à mão (de uma pessoa do TMDB ou de uma conta do Nitrate) */
    @Transactional
    public AchievementDTO concederManual(String username, String tipo, String ref) {
        User user = userRepository.findFirstByUsernameIgnoreCase(Objects.requireNonNullElse(username, "").trim())
                .orElseThrow(() -> new ResourceNotFoundException("Usuário não encontrado: " + username));
        String type = tipo(tipo);

        if (UserAchievement.MAIOR_FAN_USUARIO.equals(type)) {
            User alvo = userRepository
                    .findFirstByUsernameIgnoreCase(Objects.requireNonNullElse(ref, "").trim().replaceFirst("^@", ""))
                    .orElseThrow(() -> new ResourceNotFoundException("Usuário não encontrado: " + ref));
            revokedRepository.desbloquear(user, type, alvo.getId());
            UserAchievement conquista = achievementRepository
                    .findByUserAndTypeAndPersonTmdbId(user, type, alvo.getId())
                    .orElseGet(() -> avisar(achievementRepository.save(new UserAchievement(user, type, alvo))));
            return new AchievementDTO(conquista, null);
        }

        PersonService.Filmografia filmografia = personService.filmografia(personService.resolver(ref));
        TmdbPersonDetailDTO pessoa = filmografia.pessoa();
        revokedRepository.desbloquear(user, type, pessoa.getId());
        // a de maior fã substitui a conquista comum da mesma pessoa
        achievementRepository.findByUserAndTypeAndPersonTmdbId(user, UserAchievement.FILMOGRAFIA_COMPLETA, pessoa.getId())
                .ifPresent(achievementRepository::delete);
        UserAchievement conquista = achievementRepository
                .findByUserAndTypeAndPersonTmdbId(user, type, pessoa.getId())
                .orElseGet(() -> avisar(achievementRepository.save(new UserAchievement(user, type, pessoa.getId(),
                        pessoa.getName(), pessoa.getProfilePath(), filmografia.lancados().size()))));
        String slug = personSlugService.slug(pessoa.getId(), pessoa.getName());
        return new AchievementDTO(conquista, slug);
    }

    /**
     * painel: tira a conquista de quem recebeu, e ela não volta sozinha na próxima conferência (quem
     * tirou foi o admin: ver tudo de novo não basta). Conceder à mão desfaz.
     */
    @Transactional
    public void revogar(Long id) {
        UserAchievement conquista = achievementRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Conquista não encontrada. Id: " + id));
        // a era vai com a franquia: revogar o 007 de um ator não bloqueia a era dele em outra
        Long franquia = UserAchievement.ERA_COMPLETA.equals(conquista.getType()) ? conquista.getFranchiseTmdbId() : null;
        if (!revokedRepository.existsByUserAndTypeAndPersonTmdbIdAndFranchiseTmdbId(conquista.getUser(), conquista.getType(),
                conquista.getPersonTmdbId(), franquia)) {
            revokedRepository.save(new RevokedAchievement(conquista.getUser(), conquista.getType(), conquista.getPersonTmdbId(), franquia));
        }
        achievementRepository.delete(conquista);
    }

    /** se o admin tirou esta conquista da conta: a conferência automática não concede de novo */
    private boolean revogada(User user, String tipo, Long assunto) {
        return revokedRepository.existsByUserAndTypeAndPersonTmdbId(user, tipo, assunto);
    }

    private static String tipo(String tipo) {
        String limpo = Objects.requireNonNullElse(tipo, "").trim().toUpperCase(Locale.ROOT);
        if (!UserAchievement.MAIOR_FAN.equals(limpo) && !UserAchievement.MAIOR_FAN_USUARIO.equals(limpo)) {
            throw new ValidacaoException("Conquista desconhecida: " + tipo);
        }
        return limpo;
    }

    /** na subida, depois da sincronização do catálogo: uma falha aqui não derruba nada, só fica no log */
    @EventListener
    public void depoisDoCatalogo(FranchiseService.CatalogoSincronizado evento) {
        try {
            reclassificar();
        } catch (Exception e) {
            log.error("Reclassificação das conquistas desfeita; nenhuma mudou", e);
        }
    }

    private record Nivel(Long id, Long capitulo, Instant arquivada, String antes, String depois) {}

    /**
     * Acerta o nível das conquistas de franquia e de era já concedidas com a hierarquia do catálogo
     * (ver Hierarquia): capítulo de um universo, relíquia própria ou era arquivada. Só muda chapter_of e
     * retired_at; a data, o aviso no sino e o resto ficam como estão. Primeiro classifica todas (consulta
     * o TMDB, fora da transação): se alguma falhar, não muda nenhuma. Depois aplica todas numa transação
     * só. Rodar de novo não muda nada. Devolve quantas mudaram.
     */
    public int reclassificar() {
        List<UserAchievement> conquistas = achievementRepository.findByTypeIn(
                List.of(UserAchievement.FRANQUIA_COMPLETA, UserAchievement.ERA_COMPLETA));
        Map<Long, Long> capituloPorChave = new HashMap<>();
        Map<Long, Boolean> erasValemPorFranquia = new HashMap<>();
        try {
            for (UserAchievement c : conquistas) {
                if (UserAchievement.ERA_COMPLETA.equals(c.getType())) {
                    if (c.colecao() != null) erasValemPorFranquia.computeIfAbsent(c.colecao(), franchiseService::erasValemNa);
                } else if (!capituloPorChave.containsKey(c.getPersonTmdbId())) {
                    capituloPorChave.put(c.getPersonTmdbId(), franchiseService.capituloDaChave(c.getPersonTmdbId()).orElse(null));
                }
            }
        } catch (Exception e) {
            log.error("Reclassificação das conquistas cancelada antes de mudar qualquer uma: {}", e.getMessage());
            return 0;
        }

        Instant agora = Instant.now();
        List<Nivel> mudancas = new ArrayList<>();
        for (UserAchievement c : conquistas) {
            boolean era = UserAchievement.ERA_COMPLETA.equals(c.getType());
            Long capitulo = era ? null : capituloPorChave.get(c.getPersonTmdbId());
            boolean arquivar = era && c.colecao() != null && !erasValemPorFranquia.get(c.colecao());
            // a que já estava arquivada fica com a data de antes
            Instant arquivada = arquivar ? Objects.requireNonNullElse(c.getRetiredAt(), agora) : null;
            if (Objects.equals(capitulo, c.getChapterOf()) && Objects.equals(arquivada, c.getRetiredAt())) continue;
            mudancas.add(new Nivel(c.getId(), capitulo, arquivada, nivel(c.getChapterOf(), c.getRetiredAt()), nivel(capitulo, arquivada)));
        }
        if (mudancas.isEmpty()) {
            log.info("Reclassificação das conquistas: {} conferidas, nenhuma mudou", conquistas.size());
            return 0;
        }
        new TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            for (Nivel m : mudancas) {
                // a conquista sumiu no meio (conta excluída, admin revogou): desfaz tudo, a próxima subida refaz
                if (achievementRepository.reclassificar(m.id(), m.capitulo(), m.arquivada()) != 1) {
                    throw new IllegalStateException("A conquista " + m.id() + " não existe mais");
                }
            }
        });
        mudancas.forEach(m -> log.info("Conquista {} reclassificada: {} → {}", m.id(), m.antes(), m.depois()));
        log.info("Reclassificação das conquistas: {} conferidas, {} mudaram", conquistas.size(), mudancas.size());
        return mudancas.size();
    }

    private static String nivel(Long capitulo, Instant arquivada) {
        if (arquivada != null) return "arquivada";
        return capitulo != null ? "capítulo de " + capitulo : "relíquia";
    }

    @Transactional
    public AchievementDTO definirVisibilidade(User eu, Long id, boolean oculta) {
        UserAchievement conquista = achievementRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Conquista não encontrada. Id: " + id));
        if (!conquista.getUser().getId().equals(eu.getId())) {
            throw new ForbiddenException("Você só pode alterar as suas próprias conquistas.");
        }
        conquista.setHidden(oculta);
        return new AchievementDTO(conquista, enderecos(List.of(conquista)).get(conquista.getId()));
    }
}
