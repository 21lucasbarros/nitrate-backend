package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.entities.Actor;
import com.lucasbarros.nitrate.entities.Director;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Keyword;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.RoleType;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Representação leve e imutável de um filme para o motor híbrido de recomendação.
 * Carregada sob demanda apenas para o histórico do usuário e os candidatos recuperados (~300–500),
 * sem manter o catálogo inteiro em heap.
 *
 * Pré-computa chaves canônicas, nomes normalizados e pares de gêneros na construção (objeto cacheado
 * no Caffeine) para eliminar alocações temporárias nos loops quentes de scoring e MMR.
 */
public final class MovieFeatures {

    private static final ZoneId FUSO_BR = ZoneId.of("America/Sao_Paulo");
    private static final String[] EMPTY_STRINGS = new String[0];

    public static final class IdName {
        private final Long id;
        private final String name;
        private final String normalizedName;
        private final String normalizedKey;

        public IdName(Long id, String name) {
            this.id = id;
            this.name = name;
            this.normalizedName = normalize(name);
            this.normalizedKey = id != null ? "#" + id : this.normalizedName;
        }

        public Long id() { return id; }
        public String name() { return name; }
        public String normalizedName() { return normalizedName; }
        public String normalizedKey() { return normalizedKey; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof IdName other)) return false;
            return Objects.equals(id, other.id) && Objects.equals(name, other.name);
        }

        @Override
        public int hashCode() {
            return Objects.hash(id, name);
        }
    }

    public static final class CastFeature {
        private final Long actorId;
        private final Long actorTmdbId;
        private final String actorName;
        private final RoleType role;
        private final String normalizedName;
        private final String canonicalKey;

        public CastFeature(Long actorId, Long actorTmdbId, String actorName, RoleType role) {
            this.actorId = actorId;
            this.actorTmdbId = actorTmdbId;
            this.actorName = actorName;
            this.role = role;
            this.normalizedName = normalize(actorName);
            if (actorTmdbId != null) this.canonicalKey = "tmdb:" + actorTmdbId;
            else if (actorId != null) this.canonicalKey = "id:" + actorId;
            else this.canonicalKey = "name:" + this.normalizedName;
        }

        public Long actorId() { return actorId; }
        public Long actorTmdbId() { return actorTmdbId; }
        public String actorName() { return actorName; }
        public RoleType role() { return role; }
        public String normalizedName() { return normalizedName; }
        public String canonicalKey() { return canonicalKey; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof CastFeature other)) return false;
            return Objects.equals(actorId, other.actorId)
                    && Objects.equals(actorTmdbId, other.actorTmdbId)
                    && Objects.equals(actorName, other.actorName)
                    && role == other.role;
        }

        @Override
        public int hashCode() {
            return Objects.hash(actorId, actorTmdbId, actorName, role);
        }
    }

    private final Long id;
    private final Long tmdbId;
    private final String title;
    private final String slug;
    private final String posterPath;
    private final Integer releaseYear;
    private final LocalDate releaseDate;
    private final Double tmdbRating;
    private final Integer voteCount;
    private final Double popularity;
    private final String originalLanguage;
    private final String normalizedLanguage;
    private final Integer runtime;
    private final Double storedQualityPrior;
    private final Long directorId;
    private final Long directorTmdbId;
    private final String directorName;
    private final String normalizedDirectorName;
    private final String directorCanonicalKey;
    private final Long franchiseId;
    private final String franchiseName;
    private final String franchiseKey;
    private final List<IdName> genres;
    private final List<CastFeature> cast;
    private final List<IdName> keywords;
    private final int nitrateLikeCount;
    private final Double nitrateAvgRating;
    private final int nitrateRatingCount;

    // Derivados pré-computados uma única vez na construção (zero alocação em structuralSimilarity/scoring)
    private final String[] uniqueNormGenres;
    private final String[] uniqueNormKeywords;
    private final List<String> genrePairs;
    private final double cachedBayesianQuality;
    private final Integer cachedDecade;

    public MovieFeatures(
            Long id,
            Long tmdbId,
            String title,
            String slug,
            String posterPath,
            Integer releaseYear,
            LocalDate releaseDate,
            Double tmdbRating,
            Integer voteCount,
            Double popularity,
            String originalLanguage,
            Integer runtime,
            Double storedQualityPrior,
            Long directorId,
            Long directorTmdbId,
            String directorName,
            Long franchiseId,
            String franchiseName,
            List<IdName> genres,
            List<CastFeature> cast,
            List<IdName> keywords,
            int nitrateLikeCount,
            Double nitrateAvgRating,
            int nitrateRatingCount
    ) {
        this.id = id;
        this.tmdbId = tmdbId;
        this.title = title;
        this.slug = slug;
        this.posterPath = posterPath;
        this.releaseYear = releaseYear;
        this.releaseDate = releaseDate;
        this.tmdbRating = tmdbRating;
        this.voteCount = voteCount;
        this.popularity = popularity;
        this.originalLanguage = originalLanguage;
        this.normalizedLanguage = originalLanguage == null ? "" : normalize(originalLanguage);
        this.runtime = runtime;
        this.storedQualityPrior = storedQualityPrior;
        this.directorId = directorId;
        this.directorTmdbId = directorTmdbId;
        this.directorName = directorName;
        this.normalizedDirectorName = (directorName != null && !directorName.isBlank()) ? normalize(directorName) : null;
        if (directorTmdbId != null) this.directorCanonicalKey = "tmdb:" + directorTmdbId;
        else if (directorId != null) this.directorCanonicalKey = "id:" + directorId;
        else if (this.normalizedDirectorName != null) this.directorCanonicalKey = "name:" + this.normalizedDirectorName;
        else this.directorCanonicalKey = null;

        this.franchiseId = franchiseId;
        this.franchiseName = franchiseName;
        if (franchiseId != null) this.franchiseKey = "id:" + franchiseId;
        else if (franchiseName != null && !franchiseName.isBlank()) this.franchiseKey = "name:" + normalize(franchiseName);
        else this.franchiseKey = null;

        this.genres = genres == null ? List.of() : genres;
        this.cast = cast == null ? List.of() : cast;
        this.keywords = keywords == null ? List.of() : keywords;
        this.nitrateLikeCount = nitrateLikeCount;
        this.nitrateAvgRating = nitrateAvgRating;
        this.nitrateRatingCount = nitrateRatingCount;

        this.cachedDecade = releaseYear == null ? null : (releaseYear / 10) * 10;
        this.uniqueNormGenres = extractUniqueNormalized(this.genres);
        this.uniqueNormKeywords = extractUniqueNormalized(this.keywords);
        this.genrePairs = buildGenrePairs(this.genres);
        this.cachedBayesianQuality = computeBayesianQuality(storedQualityPrior, tmdbRating, voteCount,
                nitrateAvgRating, nitrateRatingCount);
    }

    private static String[] extractUniqueNormalized(List<IdName> items) {
        if (items == null || items.isEmpty()) return EMPTY_STRINGS;
        int n = items.size();
        String[] tmp = new String[n];
        int count = 0;
        for (int i = 0; i < n; i++) {
            String norm = items.get(i).normalizedName();
            boolean dup = false;
            for (int j = 0; j < count; j++) {
                if (tmp[j].equals(norm)) {
                    dup = true;
                    break;
                }
            }
            if (!dup) tmp[count++] = norm;
        }
        return count == n ? tmp : Arrays.copyOf(tmp, count);
    }

    private static List<String> buildGenrePairs(List<IdName> genres) {
        if (genres == null || genres.size() < 2) return List.of();
        String[] norm = new String[genres.size()];
        int count = 0;
        for (int i = 0; i < genres.size(); i++) {
            String name = genres.get(i).name();
            if (name != null && !name.isBlank()) {
                norm[count++] = genres.get(i).normalizedName();
            }
        }
        if (count < 2) return List.of();
        Arrays.sort(norm, 0, count);
        List<String> pairs = new ArrayList<>((count * (count - 1)) / 2);
        for (int i = 0; i < count; i++) {
            for (int j = i + 1; j < count; j++) {
                pairs.add(norm[i] + "|" + norm[j]);
            }
        }
        return List.copyOf(pairs);
    }

    private static double computeBayesianQuality(Double storedQualityPrior, Double tmdbRating, Integer voteCount,
                                                 Double nitrateAvgRating, int nitrateRatingCount) {
        double tmdbBayes = storedQualityPrior != null
                ? storedQualityPrior
                : Movie.calcularQualityPrior(tmdbRating, voteCount);
        if (nitrateAvgRating != null && nitrateRatingCount >= 5) {
            double nitrateBayes = ((nitrateRatingCount * nitrateAvgRating + 5.0 * 3.5) / (nitrateRatingCount + 5.0) - 1.5) / 3.5;
            nitrateBayes = Math.max(0.0, Math.min(1.0, nitrateBayes));
            double pesoNitrate = Math.min(0.45, nitrateRatingCount / (nitrateRatingCount + 25.0));
            return (1.0 - pesoNitrate) * tmdbBayes + pesoNitrate * nitrateBayes;
        }
        return tmdbBayes;
    }

    public Long id() { return id; }
    public Long tmdbId() { return tmdbId; }
    public String title() { return title; }
    public String slug() { return slug; }
    public String posterPath() { return posterPath; }
    public Integer releaseYear() { return releaseYear; }
    public LocalDate releaseDate() { return releaseDate; }
    public Double tmdbRating() { return tmdbRating; }
    public Integer voteCount() { return voteCount; }
    public Double popularity() { return popularity; }
    public String originalLanguage() { return originalLanguage; }
    public String normalizedLanguage() { return normalizedLanguage; }
    public Integer runtime() { return runtime; }
    public Double storedQualityPrior() { return storedQualityPrior; }
    public Long directorId() { return directorId; }
    public Long directorTmdbId() { return directorTmdbId; }
    public String directorName() { return directorName; }
    public String normalizedDirectorName() { return normalizedDirectorName; }
    public Long franchiseId() { return franchiseId; }
    public String franchiseName() { return franchiseName; }
    public List<IdName> genres() { return genres; }
    public List<CastFeature> cast() { return cast; }
    public List<IdName> keywords() { return keywords; }
    public int nitrateLikeCount() { return nitrateLikeCount; }
    public Double nitrateAvgRating() { return nitrateAvgRating; }
    public int nitrateRatingCount() { return nitrateRatingCount; }

    public String directorCanonicalKey() { return directorCanonicalKey; }
    public String franchiseKey() { return franchiseKey; }
    public Integer decade() { return cachedDecade; }
    public List<String> genrePairs() { return genrePairs; }
    public double bayesianQuality() { return cachedBayesianQuality; }

    public boolean jaEstreou() {
        return jaEstreou(LocalDate.now(FUSO_BR));
    }

    public boolean jaEstreou(LocalDate hoje) {
        if (releaseDate != null) return !releaseDate.isAfter(hoje);
        return releaseYear != null && releaseYear <= hoje.getYear();
    }

    /**
     * Modulador de qualidade em [0.60, 1.18] para o scoring final:
     * separa claramente filmes medianos/fracos (< 6.4) de obras sólidas/aclamadas sem premiar popularidade bruta.
     */
    public double qualityModulator() {
        return 0.60 + 0.58 * cachedBayesianQuality;
    }

    public RoleType roleOfActorByName(String actorName) {
        if (actorName == null || cast.isEmpty()) return null;
        String alvo = normalize(actorName);
        for (int i = 0; i < cast.size(); i++) {
            CastFeature c = cast.get(i);
            if (c.actorName() != null && c.normalizedName().equals(alvo)) {
                return c.role();
            }
        }
        return null;
    }

    /** Constrói uma entidade Movie leve (desconectada do JPA) para compatibilidade com DTOs e Explainer. */
    public Movie toLightweightMovie() {
        Movie m = new Movie();
        m.setId(id);
        m.setTmdbId(tmdbId);
        m.setTitle(title);
        m.setSlug(slug);
        m.setPosterPath(posterPath);
        m.setReleaseYear(releaseYear);
        m.setReleaseDate(releaseDate);
        m.setRating(tmdbRating);
        m.setVoteCount(voteCount);
        m.setPopularity(popularity);
        m.setOriginalLanguage(originalLanguage);
        m.setRuntime(runtime);
        m.setQualityPrior(storedQualityPrior);
        if (directorName != null) {
            Director d = new Director(directorName);
            d.setId(directorId);
            d.setTmdbId(directorTmdbId);
            m.setDirector(d);
        }
        if (franchiseName != null) {
            Franchise f = new Franchise(franchiseName);
            f.setId(franchiseId);
            m.setFranchise(f);
        }
        for (IdName g : genres) {
            Genre genre = new Genre(g.name());
            genre.setId(g.id());
            m.getGenres().add(genre);
        }
        for (CastFeature cf : cast) {
            Actor a = new Actor(cf.actorName());
            a.setId(cf.actorId());
            a.setTmdbId(cf.actorTmdbId());
            m.getCast().add(new MovieCast(m, a, cf.role()));
        }
        for (IdName kw : keywords) {
            Keyword k = new Keyword(kw.id(), kw.name());
            k.setId(kw.id());
            m.getKeywords().add(k);
        }
        return m;
    }

    public static MovieFeatures fromMovie(Movie m) {
        return fromMovie(m, 0, null, 0);
    }

    public static MovieFeatures fromMovie(Movie m, int nitrateLikeCount, Double nitrateAvgRating, int nitrateRatingCount) {
        List<IdName> gs = new ArrayList<>();
        if (m.getGenres() != null) {
            for (Genre g : m.getGenres()) {
                if (g != null && g.getName() != null) gs.add(new IdName(g.getId(), g.getName()));
            }
        }
        List<CastFeature> cs = new ArrayList<>();
        if (m.getCast() != null) {
            for (MovieCast mc : m.getCast()) {
                if (mc != null && mc.getActor() != null && mc.getActor().getName() != null) {
                    cs.add(new CastFeature(mc.getActor().getId(), mc.getActor().getTmdbId(),
                            mc.getActor().getName(), mc.getRole()));
                }
            }
        }
        List<IdName> kws = new ArrayList<>();
        if (m.getKeywords() != null) {
            for (Keyword kw : m.getKeywords()) {
                if (kw != null && kw.getName() != null) kws.add(new IdName(kw.getId(), kw.getName()));
            }
        }
        return new MovieFeatures(
                m.getId(),
                m.getTmdbId(),
                m.getTitle(),
                m.getSlug(),
                m.getPosterPath(),
                m.getReleaseYear(),
                m.getReleaseDate(),
                m.getRating(),
                m.getVoteCount(),
                m.getPopularity(),
                m.getOriginalLanguage(),
                m.getRuntime(),
                m.getQualityPrior(),
                m.getDirector() == null ? null : m.getDirector().getId(),
                m.getDirector() == null ? null : m.getDirector().getTmdbId(),
                m.getDirector() == null ? null : m.getDirector().getName(),
                m.getFranchise() == null ? null : m.getFranchise().getId(),
                m.getFranchise() == null ? null : m.getFranchise().getName(),
                List.copyOf(gs),
                List.copyOf(cs),
                List.copyOf(kws),
                nitrateLikeCount,
                nitrateAvgRating,
                nitrateRatingCount
        );
    }

    /**
     * Similaridade estrutural/temática entre dois filmes em [0, 1].
     * Implementação zero-alocação sobre arrays/chaves pré-computadas (preserva exatamente a fórmula original).
     */
    public static double structuralSimilarity(MovieFeatures a, MovieFeatures b, Map<String, Double> genreIdf) {
        if (a == null || b == null) return 0.0;
        if (a.id != null && a.id.equals(b.id)) return 1.0;

        double sim = 0.0;

        // 1. Mesma franquia
        if (a.franchiseKey != null && a.franchiseKey.equals(b.franchiseKey)) {
            sim += 0.50;
        }

        // 2. Mesmo diretor
        boolean mesmoDiretor = a.directorCanonicalKey != null && a.directorCanonicalKey.equals(b.directorCanonicalKey);
        if (mesmoDiretor) {
            sim += 0.34;
        }

        // 3. Atores em comum ponderados pelo menor papel (sem alocar HashMap para elencos típicos <= 16)
        double maiorPapelComum = 0.0;
        int castASize = a.cast.size();
        int castBSize = b.cast.size();
        if (castASize > 0 && castBSize > 0) {
            double simAtores = 0.0;
            if (castASize <= 16) {
                for (int j = 0; j < castBSize; j++) {
                    CastFeature cb = b.cast.get(j);
                    String keyB = cb.canonicalKey;
                    double pA = -1.0;
                    for (int i = 0; i < castASize; i++) {
                        CastFeature ca = a.cast.get(i);
                        if (ca.canonicalKey.equals(keyB)) {
                            double relA = ca.role.getRelevance();
                            if (relA > pA) pA = relA;
                        }
                    }
                    if (pA > 0.0) {
                        double fator = Math.min(pA, cb.role.getRelevance());
                        if (fator > maiorPapelComum) {
                            simAtores += maiorPapelComum * 0.10;
                            maiorPapelComum = fator;
                        } else {
                            simAtores += fator * 0.10;
                        }
                    }
                }
            } else {
                Map<String, Double> papeisA = new HashMap<>(castASize * 2);
                for (int i = 0; i < castASize; i++) {
                    CastFeature ca = a.cast.get(i);
                    papeisA.merge(ca.canonicalKey, ca.role.getRelevance(), Math::max);
                }
                for (int j = 0; j < castBSize; j++) {
                    CastFeature cb = b.cast.get(j);
                    Double pA = papeisA.get(cb.canonicalKey);
                    if (pA != null) {
                        double fator = Math.min(pA, cb.role.getRelevance());
                        if (fator > maiorPapelComum) {
                            simAtores += maiorPapelComum * 0.10;
                            maiorPapelComum = fator;
                        } else {
                            simAtores += fator * 0.10;
                        }
                    }
                }
            }
            simAtores += maiorPapelComum * 0.30;
            sim += Math.min(0.45, simAtores);
        }
        if (mesmoDiretor && maiorPapelComum >= 0.6) {
            sim += 0.12;
        }

        // 4. Keywords temáticas em comum (Jaccard zero-alocação sobre arrays já deduplicados/normalizados)
        String[] kwA = a.uniqueNormKeywords;
        String[] kwB = b.uniqueNormKeywords;
        if (kwA.length > 0 && kwB.length > 0) {
            int inter = 0;
            for (int i = 0; i < kwB.length; i++) {
                String kb = kwB[i];
                for (int j = 0; j < kwA.length; j++) {
                    if (kwA[j].equals(kb)) {
                        inter++;
                        break;
                    }
                }
            }
            if (inter > 0) {
                int union = kwA.length + kwB.length - inter;
                sim += 0.32 * ((double) inter / union);
            }
        }

        // 5. Gêneros ponderados por IDF (zero-alocação sobre arrays já deduplicados/normalizados)
        String[] gA = a.uniqueNormGenres;
        String[] gB = b.uniqueNormGenres;
        if (gA.length > 0 && gB.length > 0) {
            double inter = 0.0;
            double union = 0.0;
            for (int i = 0; i < gA.length; i++) {
                union += idfOf(genreIdf, gA[i]);
            }
            for (int i = 0; i < gB.length; i++) {
                String gb = gB[i];
                double p = idfOf(genreIdf, gb);
                boolean found = false;
                for (int j = 0; j < gA.length; j++) {
                    if (gA[j].equals(gb)) {
                        found = true;
                        break;
                    }
                }
                if (found) inter += p;
                else union += p;
            }
            if (union > 0.0) {
                sim += 0.22 * (inter / union);
            }
        }

        // 6. Proximidade de época e idioma (sinal leve de contexto cinematográfico)
        if (a.releaseYear != null && b.releaseYear != null) {
            int diff = Math.abs(a.releaseYear - b.releaseYear);
            if (diff <= 8) sim += 0.05;
            else if (diff <= 15) sim += 0.02;
        }
        if (a.originalLanguage != null && b.originalLanguage != null
                && !a.normalizedLanguage.equals("en")
                && a.normalizedLanguage.equals(b.normalizedLanguage)) {
            sim += 0.06;
        }

        return Math.min(1.0, sim);
    }

    private static double idfOf(Map<String, Double> genreIdf, String normGenre) {
        if (genreIdf == null) return 0.6;
        Double v = genreIdf.get(normGenre);
        return v != null ? v : 0.6;
    }

    public static String normalize(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MovieFeatures other)) return false;
        return Objects.equals(id, other.id) && Objects.equals(title, other.title);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, title);
    }
}
