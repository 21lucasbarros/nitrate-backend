package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.AdminStatsDTO;
import com.lucasbarros.nitrate.dto.UserSummaryDTO;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.entities.SeriesReview;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.FollowRepository;
import com.lucasbarros.nitrate.repositories.ListCommentRepository;
import com.lucasbarros.nitrate.repositories.ListLikeRepository;
import com.lucasbarros.nitrate.repositories.MovieListRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewCommentRepository;
import com.lucasbarros.nitrate.repositories.ReviewLikeRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.SeriesRepository;
import com.lucasbarros.nitrate.repositories.UserBadgeRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.repositories.WatchlistRepository;
import jakarta.persistence.EntityManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

/** números do painel de admin */
@Service
public class AdminService {

    private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");
    private static final int DIAS_GRAFICO = 30;
    private static final int TAMANHO_LISTAS = 10;
    private static final int TAMANHO_TITULOS = 8;
    private static final int TAMANHO_TRECHO = 280;

    @Autowired private UserRepository userRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private SeriesRepository seriesRepository;
    @Autowired private ReviewLikeRepository reviewLikeRepository;
    @Autowired private ReviewCommentRepository reviewCommentRepository;
    @Autowired private MovieListRepository movieListRepository;
    @Autowired private ListLikeRepository listLikeRepository;
    @Autowired private ListCommentRepository listCommentRepository;
    @Autowired private FollowRepository followRepository;
    @Autowired private WatchlistRepository watchlistRepository;
    @Autowired private UserBadgeRepository userBadgeRepository;
    @Autowired private EntityManager entityManager;

    @Transactional(readOnly = true)
    public AdminStatsDTO stats() {
        Instant agora = Instant.now();
        Instant dia = agora.minus(Duration.ofDays(1));
        Instant semana = agora.minus(Duration.ofDays(7));
        Instant duasSemanas = agora.minus(Duration.ofDays(14));
        Instant mes = agora.minus(Duration.ofDays(30));

        AdminStatsDTO.Users users = new AdminStatsDTO.Users(
                userRepository.count(),
                userRepository.countByCreatedAtAfter(semana),
                userRepository.countByCreatedAtAfter(mes),
                contarEntre("User", duasSemanas, semana),
                userRepository.countByLastSeenAtAfter(dia),
                userRepository.countByLastSeenAtAfter(semana),
                userRepository.countByLastSeenAtAfter(mes),
                contar("select count(u) from User u where u.emailVerified = true"),
                contar("select count(u) from User u where exists (select 1 from Review r where r.user = u) " +
                        "or exists (select 1 from SeriesReview s where s.user = u)"));

        AdminStatsDTO.Content content = new AdminStatsDTO.Content(
                reviewRepository.count(),
                reviewRepository.countByCreatedAtAfter(semana),
                reviewRepository.countByCreatedAtAfter(mes),
                reviewRepository.countByTextIsNotNull(),
                movieRepository.count(),
                reviewLikeRepository.count(),
                reviewCommentRepository.count(),
                movieListRepository.count(),
                listLikeRepository.count(),
                listCommentRepository.count(),
                followRepository.count(),
                watchlistRepository.count(),
                userBadgeRepository.count(),
                contar("select count(s) from SeriesReview s"),
                contarDesde("SeriesReview", semana),
                contarDesde("SeriesReview", mes),
                contar("select count(s) from SeriesReview s where s.text is not null"),
                seriesRepository.count(),
                contar("select count(l) from SeriesReviewLike l"),
                contar("select count(c) from SeriesReviewComment c"),
                contar("select count(w) from SeriesWatchlistItem w"),
                contar("select count(a) from UserAchievement a"),
                contarEntre("Review", duasSemanas, semana) + contarEntre("SeriesReview", duasSemanas, semana));

        List<AdminStatsDTO.RecentUser> recentes = userRepository
                .findAllByOrderByCreatedAtDesc(PageRequest.of(0, TAMANHO_LISTAS)).stream()
                .map(u -> new AdminStatsDTO.RecentUser(new UserSummaryDTO(u), u.getCreatedAt(), u.getLastSeenAt(),
                        reviewRepository.countByUser(u)))
                .toList();

        return new AdminStatsDTO(users, content, dias(agora), notas(), filmesDoMes(mes), seriesDoMes(mes),
                reviewsRecentes(), recentes, maisAtivos(mes), maisSeguidos());
    }

    private List<AdminStatsDTO.FollowedUser> maisSeguidos() {
        List<Object[]> linhas = entityManager
                .createQuery("select f.followed.id, count(f) from Follow f group by f.followed.id " +
                        "order by count(f) desc, f.followed.id", Object[].class)
                .setMaxResults(TAMANHO_LISTAS)
                .getResultList();
        Map<Long, User> pessoas = porId(userRepository.findAllById(ids(linhas)), User::getId);
        return linhas.stream()
                .filter(linha -> pessoas.containsKey((Long) linha[0]))
                .map(linha -> new AdminStatsDTO.FollowedUser(new UserSummaryDTO(pessoas.get((Long) linha[0])),
                        (Long) linha[1]))
                .toList();
    }

    private long contar(String jpql) {
        return entityManager.createQuery(jpql, Long.class).getSingleResult();
    }

    private long contarDesde(String entidade, Instant desde) {
        return entityManager.createQuery("select count(e) from " + entidade + " e where e.createdAt >= :desde", Long.class)
                .setParameter("desde", desde)
                .getSingleResult();
    }

    private long contarEntre(String entidade, Instant desde, Instant ate) {
        return entityManager.createQuery("select count(e) from " + entidade + " e " +
                        "where e.createdAt >= :desde and e.createdAt < :ate", Long.class)
                .setParameter("desde", desde)
                .setParameter("ate", ate)
                .getSingleResult();
    }

    /** de 0,5 a 5, todos os valores, mesmo os sem nenhuma nota */
    private List<AdminStatsDTO.RatingBucket> notas() {
        Map<Double, Long> porNota = new HashMap<>();
        Stream.of("Review", "SeriesReview").forEach(entidade -> entityManager
                .createQuery("select e.rating, count(e) from " + entidade + " e where e.rating is not null " +
                        "group by e.rating", Object[].class)
                .getResultList()
                .forEach(linha -> porNota.merge((Double) linha[0], (Long) linha[1], Long::sum)));

        List<AdminStatsDTO.RatingBucket> notas = new ArrayList<>(10);
        for (int meias = 1; meias <= 10; meias++) {
            double nota = meias / 2.0;
            notas.add(new AdminStatsDTO.RatingBucket(nota, porNota.getOrDefault(nota, 0L)));
        }
        return notas;
    }

    private List<AdminStatsDTO.TopTitle> filmesDoMes(Instant desde) {
        List<Object[]> linhas = entityManager
                .createQuery("select r.movie.id, count(r), avg(r.rating) from Review r where r.createdAt >= :desde " +
                        "group by r.movie.id order by count(r) desc, r.movie.id desc", Object[].class)
                .setParameter("desde", desde)
                .setMaxResults(TAMANHO_TITULOS)
                .getResultList();
        Map<Long, Movie> filmes = porId(movieRepository.findAllById(ids(linhas)), Movie::getId);
        return linhas.stream()
                .filter(linha -> filmes.containsKey((Long) linha[0]))
                .map(linha -> {
                    Movie m = filmes.get((Long) linha[0]);
                    return new AdminStatsDTO.TopTitle(m.getId(), m.getTmdbId(), m.getSlug(), m.getTitle(),
                            m.getReleaseYear(), m.getPosterPath(), (Long) linha[1], (Double) linha[2]);
                })
                .toList();
    }

    private List<AdminStatsDTO.TopTitle> seriesDoMes(Instant desde) {
        List<Object[]> linhas = entityManager
                .createQuery("select r.series.id, count(r), avg(r.rating) from SeriesReview r where r.createdAt >= :desde " +
                        "group by r.series.id order by count(r) desc, r.series.id desc", Object[].class)
                .setParameter("desde", desde)
                .setMaxResults(TAMANHO_TITULOS)
                .getResultList();
        Map<Long, Series> series = porId(seriesRepository.findAllById(ids(linhas)), Series::getId);
        return linhas.stream()
                .filter(linha -> series.containsKey((Long) linha[0]))
                .map(linha -> {
                    Series s = series.get((Long) linha[0]);
                    return new AdminStatsDTO.TopTitle(null, s.getTmdbId(), s.getSlug(), s.getName(),
                            s.getFirstAirYear(), s.getPosterPath(), (Long) linha[1], (Double) linha[2]);
                })
                .toList();
    }

    /** as últimas reviews com texto, de filmes e séries juntas */
    private List<AdminStatsDTO.RecentReview> reviewsRecentes() {
        Stream<AdminStatsDTO.RecentReview> filmes = entityManager
                .createQuery("select r from Review r where r.text is not null and r.text <> '' " +
                        "order by r.createdAt desc", Review.class)
                .setMaxResults(TAMANHO_TITULOS)
                .getResultList().stream()
                .map(r -> new AdminStatsDTO.RecentReview(r.getId(), "movie", new UserSummaryDTO(r.getUser()),
                        r.getMovie().getTitle(), r.getMovie().getReleaseYear(), r.getMovie().getPosterPath(),
                        r.getRating(), trecho(r.getText()), r.isSpoiler(), r.getCreatedAt()));

        Stream<AdminStatsDTO.RecentReview> series = entityManager
                .createQuery("select r from SeriesReview r where r.text is not null and r.text <> '' " +
                        "order by r.createdAt desc", SeriesReview.class)
                .setMaxResults(TAMANHO_TITULOS)
                .getResultList().stream()
                .map(r -> new AdminStatsDTO.RecentReview(r.getId(), "series", new UserSummaryDTO(r.getUser()),
                        tituloDaSerie(r), r.getSeries().getFirstAirYear(), r.getSeries().getPosterPath(),
                        r.getRating(), trecho(r.getText()), r.isSpoiler(), r.getCreatedAt()));

        return Stream.concat(filmes, series)
                .sorted(Comparator.comparing(AdminStatsDTO.RecentReview::createdAt).reversed())
                .limit(TAMANHO_TITULOS)
                .toList();
    }

    /** "Severance · T2E3", "Severance · T2" ou só "Severance" */
    private static String tituloDaSerie(SeriesReview r) {
        String nome = r.getSeries().getName();
        if (r.getSeasonNumber() == null) return nome;
        return nome + " · T" + r.getSeasonNumber() + (r.getEpisodeNumber() != null ? "E" + r.getEpisodeNumber() : "");
    }

    private static String trecho(String texto) {
        String limpo = texto.strip();
        return limpo.length() <= TAMANHO_TRECHO ? limpo : limpo.substring(0, TAMANHO_TRECHO).stripTrailing() + "…";
    }

    /** quem mais registrou filmes e séries desde `desde` */
    private List<AdminStatsDTO.TopUser> maisAtivos(Instant desde) {
        Map<Long, Long> porPessoa = new HashMap<>();
        Stream.of("Review", "SeriesReview").forEach(entidade -> entityManager
                .createQuery("select e.user.id, count(e) from " + entidade + " e where e.createdAt >= :desde " +
                        "group by e.user.id", Object[].class)
                .setParameter("desde", desde)
                .getResultList()
                .forEach(linha -> porPessoa.merge((Long) linha[0], (Long) linha[1], Long::sum)));

        List<Map.Entry<Long, Long>> primeiros = porPessoa.entrySet().stream()
                .sorted(Map.Entry.<Long, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(TAMANHO_LISTAS)
                .toList();
        Map<Long, User> pessoas = porId(userRepository.findAllById(primeiros.stream().map(Map.Entry::getKey).toList()),
                User::getId);
        return primeiros.stream()
                .filter(e -> pessoas.containsKey(e.getKey()))
                .map(e -> new AdminStatsDTO.TopUser(new UserSummaryDTO(pessoas.get(e.getKey())), e.getValue()))
                .toList();
    }

    private static List<Long> ids(List<Object[]> linhas) {
        return linhas.stream().map(linha -> (Long) linha[0]).toList();
    }

    private static <T> Map<Long, T> porId(Iterable<T> itens, Function<T, Long> id) {
        Map<Long, T> mapa = new HashMap<>();
        itens.forEach(item -> mapa.put(id.apply(item), item));
        return mapa;
    }

    /**
     * Últimos DIAS_GRAFICO dias, do mais antigo para hoje. Agrupado aqui, e não no SQL, para o dia
     * seguir o fuso de São Paulo sem depender de como o Postgres guardou o timestamp.
     */
    private List<AdminStatsDTO.Day> dias(Instant agora) {
        LocalDate hoje = LocalDate.ofInstant(agora, FUSO);
        LocalDate primeiro = hoje.minusDays(DIAS_GRAFICO - 1);
        Instant desde = primeiro.atStartOfDay(FUSO).toInstant();

        Map<LocalDate, Long> cadastros = new HashMap<>();
        entityManager.createQuery("select u.createdAt from User u where u.createdAt >= :desde", Instant.class)
                .setParameter("desde", desde)
                .getResultList()
                .forEach(t -> cadastros.merge(LocalDate.ofInstant(t, FUSO), 1L, Long::sum));

        Map<LocalDate, Set<Long>> pessoas = new HashMap<>();
        Map<LocalDate, Long> filmes = registrosPorDia("Review", desde, pessoas);
        Map<LocalDate, Long> series = registrosPorDia("SeriesReview", desde, pessoas);

        List<AdminStatsDTO.Day> dias = new ArrayList<>(DIAS_GRAFICO);
        for (LocalDate d = primeiro; !d.isAfter(hoje); d = d.plusDays(1)) {
            dias.add(new AdminStatsDTO.Day(d, cadastros.getOrDefault(d, 0L), filmes.getOrDefault(d, 0L),
                    series.getOrDefault(d, 0L), pessoas.getOrDefault(d, Set.of()).size()));
        }
        return dias;
    }

    /** registros por dia; junta em `pessoas` quem registrou em cada dia */
    private Map<LocalDate, Long> registrosPorDia(String entidade, Instant desde, Map<LocalDate, Set<Long>> pessoas) {
        Map<LocalDate, Long> registros = new HashMap<>();
        entityManager.createQuery("select e.createdAt, e.user.id from " + entidade + " e where e.createdAt >= :desde",
                        Object[].class)
                .setParameter("desde", desde)
                .getResultList()
                .forEach(linha -> {
                    LocalDate data = LocalDate.ofInstant((Instant) linha[0], FUSO);
                    registros.merge(data, 1L, Long::sum);
                    pessoas.computeIfAbsent(data, d -> new HashSet<>()).add((Long) linha[1]);
                });
        return registros;
    }
}
