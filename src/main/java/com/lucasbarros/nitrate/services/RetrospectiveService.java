package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.dto.AnnualRetrospectiveDTO;
import com.lucasbarros.nitrate.dto.AnnualRetrospectiveDTO.BingeDay;
import com.lucasbarros.nitrate.dto.AnnualRetrospectiveDTO.MonthCount;
import com.lucasbarros.nitrate.dto.AnnualRetrospectiveDTO.SeriesStats;
import com.lucasbarros.nitrate.dto.AnnualRetrospectiveDTO.TopSeries;
import com.lucasbarros.nitrate.dto.MovieDTO;
import com.lucasbarros.nitrate.dto.RetrospectiveDTO;
import com.lucasbarros.nitrate.dto.RetrospectiveDTO.Film;
import com.lucasbarros.nitrate.dto.RetrospectiveDTO.RankedItem;
import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.Series;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.SeriesReviewRepository;
import com.lucasbarros.nitrate.dto.RetrospectiveDTO.SeriesEntry;
import com.lucasbarros.nitrate.dto.SeriesDTO;
import com.lucasbarros.nitrate.entities.SeriesReview;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.*;

@Service
public class RetrospectiveService {

    private static final int TOP_DIRETORES = 5;
    private static final int TOP_GENEROS = 5;
    private static final int TOP_ATORES = 6;
    private static final int TOP_FAVORITOS = 5;
    private static final int MIN_FILMES_ATOR_RECORRENTE = 2;

    // no ano a lista é maior e o ator precisa aparecer mais para ser recorrente
    private static final int TOP_FAVORITOS_ANO = 10;
    private static final int TOP_SERIES_ANO = 5;
    private static final int MIN_FILMES_ATOR_RECORRENTE_ANO = 3;
    private static final int PRIMEIRO_ANO = 1900;
    private static final int TOP_CRIADORES = 3;
    private static final int MIN_SERIES_CRIADOR = 2;
    private static final int MIN_REGISTROS_MARATONA = 3;

    @Autowired private ReviewRepository reviewRepository;
    @Autowired private SeriesReviewRepository seriesReviewRepository;

    @Transactional(readOnly = true)
    public RetrospectiveDTO retrospectiva(User user, String mes) {
        YearMonth periodo = parseMes(mes);
        List<Review> reviews = reviewRepository.findByUserAndWatchedOnBetweenOrderByWatchedOnAsc(
                user, periodo.atDay(1), periodo.atEndOfMonth());
        ResumoFilmes resumo = resumir(reviews);

        // séries ficam à parte: não entram na contagem, na nota média nem nos rankings dos filmes
        List<SeriesEntry> series = new ArrayList<>();
        Set<Long> seriesDistintas = new HashSet<>();
        for (SeriesReview review : seriesReviewRepository.findByUserAndWatchedOnBetweenOrderByWatchedOnAsc(
                user, periodo.atDay(1), periodo.atEndOfMonth())) {
            seriesDistintas.add(review.getSeries().getId());
            series.add(new SeriesEntry(new SeriesDTO(review.getSeries()), review.getSeasonNumber(),
                    review.getEpisodeNumber(), review.getRating(), review.isLiked(), review.getWatchedOn()));
        }

        return new RetrospectiveDTO(
                user.getUsername(),
                user.getName(),
                periodo.toString(),
                reviews.size(),
                resumo.comTexto(),
                resumo.curtidos(),
                resumo.media(),
                resumo.distribuicao(),
                ranking(resumo.porDiretor(), TOP_DIRETORES, 1),
                ranking(resumo.porGenero(), TOP_GENEROS, 1),
                ranking(resumo.porAtor(), TOP_ATORES, MIN_FILMES_ATOR_RECORRENTE),
                favoritos(resumo.filmes(), TOP_FAVORITOS),
                resumo.filmes(),
                seriesDistintas.size(),
                series);
    }

    @Transactional(readOnly = true)
    public AnnualRetrospectiveDTO retrospectivaAnual(User user, int ano) {
        if (ano < PRIMEIRO_ANO || ano > Year.now().getValue() + 1) {
            throw new ValidacaoException("Ano inválido");
        }
        LocalDate inicio = LocalDate.of(ano, 1, 1);
        LocalDate fim = LocalDate.of(ano, 12, 31);
        List<Review> reviews = reviewRepository.findByUserAndWatchedOnBetweenOrderByWatchedOnAsc(user, inicio, fim);
        List<SeriesReview> registrosSeries =
                seriesReviewRepository.findByUserAndWatchedOnBetweenOrderByWatchedOnAsc(user, inicio, fim);
        ResumoFilmes resumo = resumir(reviews);

        int[] filmesPorMes = new int[12];
        int[] seriesPorMes = new int[12];
        Set<LocalDate> dias = new HashSet<>();
        int reassistidos = 0;
        for (Review review : reviews) {
            filmesPorMes[review.getWatchedOn().getMonthValue() - 1]++;
            dias.add(review.getWatchedOn());
            if (review.isRewatch()) reassistidos++;
        }

        // por série: a maior nota, se curtiu em algum registro e quantos registros teve (na ordem em que apareceu)
        Map<Long, SerieDoAno> porSerie = new LinkedHashMap<>();
        for (SeriesReview review : registrosSeries) {
            seriesPorMes[review.getWatchedOn().getMonthValue() - 1]++;
            dias.add(review.getWatchedOn());
            porSerie.computeIfAbsent(review.getSeries().getId(), id -> new SerieDoAno(review.getSeries()))
                    .somar(review.getRating(), review.isLiked());
        }

        List<MonthCount> meses = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            meses.add(new MonthCount(YearMonth.of(ano, i + 1).toString(), filmesPorMes[i], seriesPorMes[i]));
        }

        List<Film> filmes = resumo.filmes();
        return new AnnualRetrospectiveDTO(
                user.getUsername(),
                user.getName(),
                ano,
                reviews.size(),
                resumo.comTexto(),
                resumo.curtidos(),
                reassistidos,
                dias.size(),
                resumo.media(),
                resumo.distribuicao(),
                ranking(resumo.porDiretor(), TOP_DIRETORES, 1),
                ranking(resumo.porGenero(), TOP_GENEROS, 1),
                ranking(resumo.porAtor(), TOP_ATORES, MIN_FILMES_ATOR_RECORRENTE_ANO),
                favoritos(filmes, TOP_FAVORITOS_ANO),
                filmes.isEmpty() ? null : filmes.getFirst(),
                filmes.isEmpty() ? null : filmes.getLast(),
                meses,
                porSerie.size(),
                registrosSeries.size(),
                seriesDoAno(porSerie.values()),
                estatisticasSeries(registrosSeries, porSerie.values()));
    }

    private SeriesStats estatisticasSeries(List<SeriesReview> registros, Collection<SerieDoAno> series) {
        int episodios = 0;
        int temporadas = 0;
        int completas = 0;
        int comTexto = 0;
        int curtidos = 0;
        int reassistidos = 0;
        double somaNotas = 0;
        int comNota = 0;
        Map<LocalDate, List<SeriesReview>> porDia = new TreeMap<>();
        for (SeriesReview r : registros) {
            // temporada nula = a série inteira; episódio nulo = a temporada inteira
            if (r.getSeasonNumber() == null) completas++;
            else if (r.getEpisodeNumber() == null) temporadas++;
            else episodios++;
            if (r.getText() != null) comTexto++;
            if (r.isLiked()) curtidos++;
            if (r.isRewatch()) reassistidos++;
            if (r.getRating() != null) {
                somaNotas += r.getRating();
                comNota++;
            }
            porDia.computeIfAbsent(r.getWatchedOn(), d -> new ArrayList<>()).add(r);
        }

        Map<String, Integer> porGenero = new HashMap<>();
        Map<String, Integer> porCriador = new HashMap<>();
        for (SerieDoAno s : series) {
            for (String genero : s.series.getGenres()) porGenero.merge(genero, 1, Integer::sum);
            if (s.series.getCreators() != null) {
                // "Vince Gilligan, Peter Gould": cada nome conta uma vez por série
                Set<String> criadores = new HashSet<>();
                for (String nome : s.series.getCreators().split(",")) {
                    if (!nome.isBlank()) criadores.add(nome.trim());
                }
                for (String nome : criadores) porCriador.merge(nome, 1, Integer::sum);
            }
        }

        // a mais acompanhada: mais registros; empate fica com a que apareceu primeiro no ano
        SerieDoAno maisVista = null;
        for (SerieDoAno s : series) {
            if (maisVista == null || s.registros > maisVista.registros) maisVista = s;
        }

        // o dia de maratona: mais registros num dia (empate fica com o primeiro do ano)
        BingeDay maratona = null;
        for (Map.Entry<LocalDate, List<SeriesReview>> dia : porDia.entrySet()) {
            int total = dia.getValue().size();
            if (total < MIN_REGISTROS_MARATONA || (maratona != null && total <= maratona.entries())) continue;
            Map<Long, Integer> porSerieNoDia = new LinkedHashMap<>();
            Map<Long, Series> serieDoId = new HashMap<>();
            for (SeriesReview r : dia.getValue()) {
                porSerieNoDia.merge(r.getSeries().getId(), 1, Integer::sum);
                serieDoId.putIfAbsent(r.getSeries().getId(), r.getSeries());
            }
            Map.Entry<Long, Integer> principal = Collections.max(porSerieNoDia.entrySet(), Map.Entry.comparingByValue());
            maratona = new BingeDay(dia.getKey(), total, new SeriesDTO(serieDoId.get(principal.getKey())), principal.getValue());
        }

        return new SeriesStats(
                episodios,
                temporadas,
                completas,
                comTexto,
                curtidos,
                reassistidos,
                comNota == 0 ? null : Math.round(somaNotas / comNota * 10) / 10.0,
                ranking(porGenero, TOP_GENEROS, 1),
                ranking(porCriador, TOP_CRIADORES, MIN_SERIES_CRIADOR),
                maisVista == null ? null : maisVista.paraDTO(),
                maratona);
    }

    /** meses em que a pessoa registrou algum filme ou série, do mais recente para o mais antigo */
    @Transactional(readOnly = true)
    public List<String> mesesDisponiveis(User user) {
        SortedSet<YearMonth> meses = new TreeSet<>(Comparator.reverseOrder());
        for (LocalDate data : reviewRepository.findDatasAssistidas(user)) {
            meses.add(YearMonth.from(data));
        }
        for (LocalDate data : seriesReviewRepository.findDatasAssistidas(user)) {
            meses.add(YearMonth.from(data));
        }
        List<String> resultado = new ArrayList<>();
        for (YearMonth mes : meses) resultado.add(mes.toString());
        return resultado;
    }

    /** o que o mês e o ano calculam igual a partir dos filmes do período */
    private record ResumoFilmes(int comTexto, int curtidos, Double media, Map<String, Integer> distribuicao,
                                Map<String, Integer> porDiretor, Map<String, Integer> porGenero,
                                Map<String, Integer> porAtor, List<Film> filmes) {}

    private ResumoFilmes resumir(List<Review> reviews) {
        Map<String, Integer> porDiretor = new HashMap<>();
        Map<String, Integer> porGenero = new HashMap<>();
        Map<String, Integer> porAtor = new HashMap<>();
        Map<String, Integer> distribuicao = new LinkedHashMap<>();
        for (double nota = 0.5; nota <= 5.0; nota += 0.5) {
            distribuicao.put(String.valueOf(nota), 0);
        }

        int comTexto = 0;
        int curtidos = 0;
        double somaNotas = 0;
        int comNota = 0;
        List<Film> filmes = new ArrayList<>();

        for (Review review : reviews) {
            Movie filme = review.getMovie();
            if (review.getText() != null) comTexto++;
            if (review.isLiked()) curtidos++;
            if (review.getRating() != null) {
                somaNotas += review.getRating();
                comNota++;
                distribuicao.merge(String.valueOf(review.getRating()), 1, Integer::sum);
            }

            if (filme.getDirector() != null) {
                porDiretor.merge(filme.getDirector().getName(), 1, Integer::sum);
            }
            for (Genre genero : filme.getGenres()) {
                porGenero.merge(genero.getName(), 1, Integer::sum);
            }
            // um ator conta uma vez por filme, mesmo se aparecer duplicado no elenco
            Set<String> atoresDoFilme = new HashSet<>();
            for (MovieCast membro : filme.getCast()) {
                atoresDoFilme.add(membro.getActor().getName());
            }
            for (String ator : atoresDoFilme) {
                porAtor.merge(ator, 1, Integer::sum);
            }

            filmes.add(new Film(new MovieDTO(filme), review.getRating(), review.isLiked(), review.getWatchedOn()));
        }

        Double media = comNota == 0 ? null : Math.round(somaNotas / comNota * 10) / 10.0;
        return new ResumoFilmes(comTexto, curtidos, media, distribuicao, porDiretor, porGenero, porAtor, filmes);
    }

    // maiores contagens primeiro; empate em ordem alfabética
    private List<RankedItem> ranking(Map<String, Integer> contagem, int limite, int minimo) {
        List<RankedItem> itens = new ArrayList<>();
        for (Map.Entry<String, Integer> e : contagem.entrySet()) {
            if (e.getValue() >= minimo) itens.add(new RankedItem(e.getKey(), e.getValue()));
        }
        itens.sort(Comparator.comparingInt(RankedItem::count).reversed().thenComparing(RankedItem::name));
        return itens.size() > limite ? itens.subList(0, limite) : itens;
    }

    // favoritos: maior nota primeiro; curtida desempata; só entra quem teve nota ou curtida
    // um filme reassistido aparece uma vez só, com o registro mais bem avaliado
    private List<Film> favoritos(List<Film> filmes, int limite) {
        List<Film> candidatos = new ArrayList<>();
        for (Film f : filmes) {
            if (f.rating() != null || f.liked()) candidatos.add(f);
        }
        candidatos.sort(Comparator
                .comparingDouble((Film f) -> f.rating() == null ? 0 : f.rating()).reversed()
                .thenComparing(Film::liked, Comparator.reverseOrder())
                .thenComparing(Film::watchedOn, Comparator.reverseOrder()));
        Set<Long> vistos = new HashSet<>();
        List<Film> resultado = new ArrayList<>();
        for (Film f : candidatos) {
            if (resultado.size() == limite) break;
            if (vistos.add(f.movie().getId())) resultado.add(f);
        }
        return resultado;
    }

    /** acumula os registros de uma série no ano */
    private static final class SerieDoAno {
        private final Series series;
        private Double nota;
        private boolean curtida;
        private int registros;

        private SerieDoAno(Series series) {
            this.series = series;
        }

        private void somar(Double notaDoRegistro, boolean curtiu) {
            if (notaDoRegistro != null && (nota == null || notaDoRegistro > nota)) nota = notaDoRegistro;
            curtida |= curtiu;
            registros++;
        }

        private TopSeries paraDTO() {
            return new TopSeries(new SeriesDTO(series), nota, curtida, registros);
        }
    }

    // série do ano: maior nota, depois curtida, depois a mais acompanhada (mais registros), depois o nome
    private List<TopSeries> seriesDoAno(Collection<SerieDoAno> series) {
        List<SerieDoAno> ordenadas = new ArrayList<>(series);
        ordenadas.sort(Comparator
                .comparingDouble((SerieDoAno s) -> s.nota == null ? 0 : s.nota).reversed()
                .thenComparing((SerieDoAno s) -> s.curtida, Comparator.reverseOrder())
                .thenComparing((SerieDoAno s) -> s.registros, Comparator.reverseOrder())
                .thenComparing(s -> s.series.getName(), Comparator.nullsLast(String.CASE_INSENSITIVE_ORDER)));
        List<TopSeries> resultado = new ArrayList<>();
        for (SerieDoAno s : ordenadas.subList(0, Math.min(TOP_SERIES_ANO, ordenadas.size()))) {
            resultado.add(s.paraDTO());
        }
        return resultado;
    }

    private YearMonth parseMes(String mes) {
        try {
            return YearMonth.parse(mes);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new ValidacaoException("Mês inválido, use o formato AAAA-MM (ex.: 2026-10)");
        }
    }

}
