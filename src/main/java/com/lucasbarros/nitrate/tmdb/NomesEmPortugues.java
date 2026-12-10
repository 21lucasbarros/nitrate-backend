package com.lucasbarros.nitrate.tmdb;

import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieSummaryDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonCreditDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonSearchResponseDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPopularResponseDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvListResponseDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvSummaryDTO;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Nomes e títulos em português e, sem tradução, em inglês. Pedido em pt-BR, o TMDB devolve o nome
 * original quando ninguém traduziu ("전도연", "해피 엔드"); em en-US, o nome em inglês ("Jeon Do-yeon",
 * "Happy End"). O TmdbClient pede em pt-BR e, só quando algo ficou sem tradução, pede de novo em
 * en-US e completa com o que veio (casando pelo id).
 *
 * Títulos: sem tradução quando o pt-BR repete o original e a língua original não é português nem
 * inglês. Pessoas (o TMDB não diz qual é o nome original de todas): quando o nome não está em
 * letras latinas; nomes latinos são os mesmos em inglês.
 */
public final class NomesEmPortugues {

    private NomesEmPortugues() {}

    /** só letras latinas (com ou sem acento): "Γιώργος Λάνθιμος" e "전도연" não são */
    public static boolean latino(String nome) {
        if (nome == null || nome.isBlank()) return false;
        return nome.codePoints()
                .filter(Character::isLetter)
                .allMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN);
    }

    static boolean faltaTitulo(String titulo, String original, String lingua) {
        if (titulo == null || titulo.isBlank()) return true;
        if (original == null) return !latino(titulo);
        return titulo.equals(original) && !"pt".equals(lingua) && !"en".equals(lingua);
    }

    static boolean faltaNome(String nome) {
        return nome != null && !nome.isBlank() && !latino(nome);
    }

    // ---------- filmes ----------

    static boolean falta(TmdbPopularResponseDTO filmes) {
        return filmes.getResults().stream().anyMatch(NomesEmPortugues::falta);
    }

    static void completar(TmdbPopularResponseDTO pt, TmdbPopularResponseDTO en) {
        porId(pt.getResults(), en.getResults(), TmdbMovieSummaryDTO::getId, NomesEmPortugues::falta,
                TmdbMovieSummaryDTO::getTitle, TmdbMovieSummaryDTO::setTitle);
    }

    private static boolean falta(TmdbMovieSummaryDTO f) {
        return faltaTitulo(f.getTitle(), f.getOriginalTitle(), f.getOriginalLanguage());
    }

    static boolean falta(TmdbMovieDetailDTO filme) {
        if (faltaTitulo(filme.getTitle(), filme.getOriginalTitle(), filme.getOriginalLanguage())) return true;
        if (filme.getCredits() == null) return false;
        return Stream.concat(filme.getCredits().getCast().stream().map(m -> m.getName()),
                filme.getCredits().getCrew().stream().map(m -> m.getName())).anyMatch(NomesEmPortugues::faltaNome);
    }

    static void completar(TmdbMovieDetailDTO pt, TmdbMovieDetailDTO en) {
        if (faltaTitulo(pt.getTitle(), pt.getOriginalTitle(), pt.getOriginalLanguage()) && preenchido(en.getTitle())) {
            pt.setTitle(en.getTitle());
        }
        if (pt.getCredits() == null || en.getCredits() == null) return;
        porId(pt.getCredits().getCast(), en.getCredits().getCast(), m -> m.getId(), m -> faltaNome(m.getName()),
                m -> m.getName(), (m, nome) -> m.setName(nome));
        porId(pt.getCredits().getCrew(), en.getCredits().getCrew(), m -> m.getId(), m -> faltaNome(m.getName()),
                m -> m.getName(), (m, nome) -> m.setName(nome));
    }

    static boolean falta(TmdbCollectionDetailDTO colecao) {
        return faltaNome(colecao.getName()) || colecao.getParts().stream().anyMatch(NomesEmPortugues::falta);
    }

    static void completar(TmdbCollectionDetailDTO pt, TmdbCollectionDetailDTO en) {
        if (faltaNome(pt.getName()) && preenchido(en.getName())) pt.setName(en.getName());
        porId(pt.getParts(), en.getParts(), TmdbCollectionDetailDTO.Part::getId, NomesEmPortugues::falta,
                TmdbCollectionDetailDTO.Part::getTitle, TmdbCollectionDetailDTO.Part::setTitle);
    }

    private static boolean falta(TmdbCollectionDetailDTO.Part f) {
        return faltaTitulo(f.getTitle(), f.getOriginalTitle(), f.getOriginalLanguage());
    }

    // ---------- pessoas ----------

    static boolean falta(TmdbPersonSearchResponseDTO pessoas) {
        return pessoas.getResults().stream().anyMatch(p -> faltaNome(p.getName()));
    }

    static void completar(TmdbPersonSearchResponseDTO pt, TmdbPersonSearchResponseDTO en) {
        porId(pt.getResults(), en.getResults(), TmdbPersonSearchResponseDTO.Result::getId, p -> faltaNome(p.getName()),
                TmdbPersonSearchResponseDTO.Result::getName, TmdbPersonSearchResponseDTO.Result::setName);
    }

    /** o nome da pessoa e os títulos da filmografia (quando veio junto) */
    static boolean falta(TmdbPersonDetailDTO pessoa) {
        return faltaNome(pessoa.getName()) || creditos(pessoa).anyMatch(NomesEmPortugues::falta);
    }

    static void completar(TmdbPersonDetailDTO pt, TmdbPersonDetailDTO en) {
        if (faltaNome(pt.getName()) && preenchido(en.getName())) pt.setName(en.getName());
        for (Function<TmdbPersonDetailDTO, List<TmdbPersonCreditDTO>> lista : List.<Function<TmdbPersonDetailDTO, List<TmdbPersonCreditDTO>>>of(
                p -> p.getMovieCredits().getCast(), p -> p.getMovieCredits().getCrew(),
                p -> p.getTvCredits().getCast(), p -> p.getTvCredits().getCrew())) {
            porId(lista.apply(pt), lista.apply(en), TmdbPersonCreditDTO::getId, NomesEmPortugues::falta,
                    TmdbPersonCreditDTO::getTitle, TmdbPersonCreditDTO::trocarTitulo);
        }
    }

    private static Stream<TmdbPersonCreditDTO> creditos(TmdbPersonDetailDTO pessoa) {
        return Stream.of(pessoa.getMovieCredits().getCast(), pessoa.getMovieCredits().getCrew(),
                pessoa.getTvCredits().getCast(), pessoa.getTvCredits().getCrew()).flatMap(List::stream);
    }

    private static boolean falta(TmdbPersonCreditDTO c) {
        return faltaTitulo(c.getTitle(), c.getOriginalTitle(), c.getOriginalLanguage());
    }

    // ---------- séries ----------

    static boolean falta(TmdbTvListResponseDTO series) {
        return series.getResults().stream().anyMatch(NomesEmPortugues::falta);
    }

    static void completar(TmdbTvListResponseDTO pt, TmdbTvListResponseDTO en) {
        porId(pt.getResults(), en.getResults(), TmdbTvSummaryDTO::getId, NomesEmPortugues::falta,
                TmdbTvSummaryDTO::getName, TmdbTvSummaryDTO::setName);
    }

    private static boolean falta(TmdbTvSummaryDTO s) {
        return faltaTitulo(s.getName(), s.getOriginalName(), s.getOriginalLanguage());
    }

    /** o nome da série, quem criou e o elenco (quando veio junto) */
    static boolean falta(TmdbTvDetailDTO serie) {
        if (faltaTitulo(serie.getName(), serie.getOriginalName(), serie.getOriginalLanguage())) return true;
        if (serie.getCreatedBy().stream().anyMatch(c -> faltaNome(c.getName()))) return true;
        return serie.getAggregateCredits() != null
                && serie.getAggregateCredits().getCast().stream().anyMatch(m -> faltaNome(m.getName()));
    }

    static void completar(TmdbTvDetailDTO pt, TmdbTvDetailDTO en) {
        if (faltaTitulo(pt.getName(), pt.getOriginalName(), pt.getOriginalLanguage()) && preenchido(en.getName())) {
            pt.setName(en.getName());
        }
        porId(pt.getCreatedBy(), en.getCreatedBy(), TmdbTvDetailDTO.Creator::getId, c -> faltaNome(c.getName()),
                TmdbTvDetailDTO.Creator::getName, TmdbTvDetailDTO.Creator::setName);
        if (pt.getAggregateCredits() != null && en.getAggregateCredits() != null) {
            porId(pt.getAggregateCredits().getCast(), en.getAggregateCredits().getCast(), TmdbTvDetailDTO.CastMember::getId,
                    m -> faltaNome(m.getName()), TmdbTvDetailDTO.CastMember::getName, TmdbTvDetailDTO.CastMember::setName);
        }
    }

    // ---------- ----------

    /** troca, nos itens sem tradução, o nome pelo do mesmo id na resposta em inglês */
    private static <T> void porId(List<T> pt, List<T> en, Function<T, Long> id, Predicate<T> falta,
                                  Function<T, String> nome, BiConsumer<T, String> trocar) {
        if (pt == null || en == null) return;
        Map<Long, String> emIngles = new HashMap<>();
        for (T item : en) {
            String valor = nome.apply(item);
            if (id.apply(item) != null && preenchido(valor)) emIngles.putIfAbsent(id.apply(item), valor);
        }
        for (T item : pt) {
            if (!falta.test(item)) continue;
            String valor = emIngles.get(id.apply(item));
            if (valor != null) trocar.accept(item, valor);
        }
    }

    private static boolean preenchido(String valor) {
        return valor != null && !valor.isBlank();
    }
}
