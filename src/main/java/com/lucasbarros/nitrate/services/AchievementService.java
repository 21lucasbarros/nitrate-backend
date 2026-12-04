package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.dto.AchievementDTO;
import com.lucasbarros.nitrate.dto.AdminAchievementAwardDTO;
import com.lucasbarros.nitrate.dto.MovieCreditsDTO;
import com.lucasbarros.nitrate.dto.PersonProgressDTO;
import com.lucasbarros.nitrate.dto.UserSummaryDTO;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Conquistas do perfil. A principal é a filmografia completa: ter visto todos os filmes já
 * lançados de um diretor ou ator (os mesmos que a página da pessoa mostra). Para os superfãs
 * escolhidos a dedo, completar a filmografia vale a conquista "Maior fã", com card especial.
 * Confere ao abrir a página da pessoa e, em segundo plano, depois de registrar um filme (direção
 * e elenco principal). O admin também pode conceder a "Maior fã" à mão pelo painel.
 */
@Service
public class AchievementService {

    private static final Logger log = LoggerFactory.getLogger(AchievementService.class);

    // com um ou dois filmes lançados, "viu tudo" não diz nada
    public static final int MINIMO_FILMES = 5;
    // depois de registrar um filme, quantos do elenco conferir (cada um é uma filmografia do TMDB)
    private static final int ELENCO_CONFERIDO = 5;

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

    // conferências esperando na fila, por conta: os filmes registrados desde que a da conta foi
    // agendada. No máximo uma por conta na fila; um registro novo só soma o filme a ela
    private final Map<Long, Set<Long>> conferenciasPendentes = new ConcurrentHashMap<>();
    private static final int FILMES_POR_CONFERENCIA_MAX = 20;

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
        if (conquista.isEmpty() && lancados.size() >= MINIMO_FILMES && vistos == lancados.size()) {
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

    /** séries do elenco que você registrou; não entram no progresso nem nas conquistas, só marcam o pôster */
    private Set<Long> seriesAssistidas(User user, TmdbPersonDetailDTO pessoa) {
        Set<Long> tmdbIds = new HashSet<>();
        pessoa.getTvCredits().getCast().forEach(c -> tmdbIds.add(c.getId()));
        return tmdbIds.isEmpty() ? Set.of() : new LinkedHashSet<>(seriesReviewRepository.findTmdbIdsAssistidos(user, tmdbIds));
    }

    private UserAchievement conceder(User user, TmdbPersonDetailDTO pessoa, int filmes, String tipo) {
        try {
            return achievementRepository.save(new UserAchievement(user, tipo,
                    pessoa.getId(), pessoa.getName(), pessoa.getProfilePath(), filmes));
        } catch (DataIntegrityViolationException e) {
            // a conferência em segundo plano e a página chegaram juntas: fica a que entrou primeiro
            return achievementRepository
                    .findByUserAndTypeAndPersonTmdbId(user, tipo, pessoa.getId())
                    .orElseThrow(() -> e);
        }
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

    /** aba Conquistas: a dona vê também as que tirou do perfil; quem visita, só as visíveis */
    @Transactional(readOnly = true)
    public List<AchievementDTO> doUsuario(String username, User quemVe) {
        User user = userRepository.findFirstByUsernameIgnoreCase(Objects.requireNonNullElse(username, "").trim())
                .orElseThrow(() -> new ResourceNotFoundException("Usuário não encontrado: " + username));
        boolean dona = quemVe != null && quemVe.getId().equals(user.getId());
        List<UserAchievement> conquistas = dona
                ? achievementRepository.findByUserOrderByAchievedAtDesc(user)
                : achievementRepository.findByUserAndHiddenFalseOrderByAchievedAtDesc(user);
        Map<Long, String> nomes = new HashMap<>();
        conquistas.stream().filter(c -> c.getSubjectUsername() == null)
                .forEach(c -> nomes.put(c.getPersonTmdbId(), c.getPersonName()));
        Map<Long, String> slugs = personSlugService.slugs(nomes);
        return conquistas.stream()
                .map(c -> new AchievementDTO(c, c.getSubjectUsername() == null ? slugs.get(c.getPersonTmdbId()) : null))
                .toList();
    }

    /** painel: todas as conquistas concedidas, da mais recente para a mais antiga */
    @Transactional(readOnly = true)
    public List<AdminAchievementAwardDTO> todas() {
        List<UserAchievement> conquistas = achievementRepository.findAllByOrderByAchievedAtDesc();
        Map<Long, String> nomes = new HashMap<>();
        conquistas.stream().filter(c -> c.getSubjectUsername() == null)
                .forEach(c -> nomes.put(c.getPersonTmdbId(), c.getPersonName()));
        Map<Long, String> slugs = personSlugService.slugs(nomes);
        return conquistas.stream()
                .map(c -> new AdminAchievementAwardDTO(new UserSummaryDTO(c.getUser()),
                        new AchievementDTO(c, c.getSubjectUsername() == null ? slugs.get(c.getPersonTmdbId()) : null)))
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
            UserAchievement conquista = achievementRepository
                    .findByUserAndTypeAndPersonTmdbId(user, type, alvo.getId())
                    .orElseGet(() -> achievementRepository.save(new UserAchievement(user, type, alvo)));
            return new AchievementDTO(conquista, null);
        }

        PersonService.Filmografia filmografia = personService.filmografia(personService.resolver(ref));
        TmdbPersonDetailDTO pessoa = filmografia.pessoa();
        // a de maior fã substitui a conquista comum da mesma pessoa
        achievementRepository.findByUserAndTypeAndPersonTmdbId(user, UserAchievement.FILMOGRAFIA_COMPLETA, pessoa.getId())
                .ifPresent(achievementRepository::delete);
        UserAchievement conquista = achievementRepository
                .findByUserAndTypeAndPersonTmdbId(user, type, pessoa.getId())
                .orElseGet(() -> achievementRepository.save(new UserAchievement(user, type, pessoa.getId(),
                        pessoa.getName(), pessoa.getProfilePath(), filmografia.lancados().size())));
        String slug = personSlugService.slug(pessoa.getId(), pessoa.getName());
        return new AchievementDTO(conquista, slug);
    }

    /** painel: tira a conquista de quem recebeu */
    @Transactional
    public void revogar(Long id) {
        UserAchievement conquista = achievementRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Conquista não encontrada. Id: " + id));
        achievementRepository.delete(conquista);
    }

    private static String tipo(String tipo) {
        String limpo = Objects.requireNonNullElse(tipo, "").trim().toUpperCase(Locale.ROOT);
        if (!UserAchievement.MAIOR_FAN.equals(limpo) && !UserAchievement.MAIOR_FAN_USUARIO.equals(limpo)) {
            throw new ValidacaoException("Conquista desconhecida: " + tipo);
        }
        return limpo;
    }

    @Transactional
    public AchievementDTO definirVisibilidade(User eu, Long id, boolean oculta) {
        UserAchievement conquista = achievementRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Conquista não encontrada. Id: " + id));
        if (!conquista.getUser().getId().equals(eu.getId())) {
            throw new ForbiddenException("Você só pode alterar as suas próprias conquistas.");
        }
        conquista.setHidden(oculta);
        String slug = conquista.getSubjectUsername() != null
                ? null
                : personSlugService.slugs(Map.of(conquista.getPersonTmdbId(), conquista.getPersonName()))
                        .get(conquista.getPersonTmdbId());
        return new AchievementDTO(conquista, slug);
    }
}
