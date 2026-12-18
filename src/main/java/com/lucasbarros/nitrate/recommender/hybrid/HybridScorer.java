package com.lucasbarros.nitrate.recommender.hybrid;

import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.graph.ConnectionType;
import com.lucasbarros.nitrate.recommender.ExplanationFactor;
import com.lucasbarros.nitrate.recommender.ExplanationFactor.Chronology;
import com.lucasbarros.nitrate.recommender.RecommendationExplainer;
import com.lucasbarros.nitrate.recommender.RecommendationResult;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool.AnchorHit;
import com.lucasbarros.nitrate.recommender.hybrid.CandidatePool.SocialHit;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.CastFeature;
import com.lucasbarros.nitrate.recommender.hybrid.MovieFeatures.IdName;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.Anchor;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.FranchiseAffinity;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.FranchiseStatus;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile.MovieInteraction;
import com.lucasbarros.nitrate.taste.TasteMatcher;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Estágio 2: Pontuação híbrida multi-sinal sobre o conjunto enxuto de candidatos (~200–500).
 *
 * - Pesos adaptativos por maturidade do usuário (cold-start, em formação, consolidado);
 * - Redistribuição automática do peso colaborativo quando o candidato ainda não tem histórico CF
 *   (evita punir filmes novos ou de nicho);
 * - Modulador de qualidade bayesiana (TMDB + Nitrate);
 * - Penalidade negativa estruturada (similaridade com rejeitados + aversões aprendidas + dispensados);
 * - Desenviesamento suave de popularidade (evita "IMDb Top 250" genérico para todo mundo);
 * - Limiar mínimo de relevância: prefere retornar menos resultados do que preencher com filmes fracos.
 */
public class HybridScorer {

    // Limiar mínimo de relevância: abaixo disso o filme não merece ocupar vaga na recomendação
    private static final double MIN_RELEVANCE_SCORE = 0.12;
    // Penalidades negativas exponenciais
    private static final double ALPHA_REJECTED_SIM = 1.25;
    private static final double ALPHA_ENTITY_AVERSION = 1.15;
    private static final double ALPHA_DISMISSED_SIM = 0.55;

    public record ScoredCandidate(
            MovieFeatures movie,
            double score,
            int facetIndex,
            boolean serendipityEligible,
            double serendipityScore,
            String quizMotif,
            List<String> legacyReasons,
            List<ExplanationFactor> factors
    ) {
        public RecommendationResult toRecommendationResult() {
            double rounded = Math.round(score * 1000.0) / 1000.0;
            return new RecommendationResult(movie.toLightweightMovie(), rounded, legacyReasons, factors);
        }
    }

    private final TasteMatcher tasteMatcher;

    public HybridScorer(TasteMatcher tasteMatcher) {
        this.tasteMatcher = tasteMatcher;
    }

    public List<ScoredCandidate> scoreAll(UserTasteProfile profile, CandidatePool pool) {
        if (pool == null || pool.candidates().isEmpty()) return List.of();

        Map<Long, Anchor> anchorsById = new HashMap<>(profile.positiveAnchors().size() * 2);
        for (Anchor a : profile.positiveAnchors()) {
            anchorsById.put(a.movieId(), a);
        }

        // Histórico positivo completo ordenado por peso (para atribuir filmes reais nas explicações, mesmo além das 24 âncoras)
        List<MovieInteraction> positiveHistory = profile.interactionsByMovie().values().stream()
                .filter(mi -> mi.signal() > 0.05 && mi.features() != null)
                .sorted(Comparator.comparingDouble(MovieInteraction::combinedWeight).reversed())
                .toList();

        // Pesos dinâmicos conforme a maturidade do histórico
        Weights weights = weightsFor(profile);
        boolean hasQuiz = profile.quizPreferences() != null && !profile.quizPreferences().vazia()
                && tasteMatcher != null;
        LocalDate hoje = LocalDate.now(ZoneId.of("America/Sao_Paulo"));

        List<ScoredCandidate> scored = new ArrayList<>(pool.candidates().size());

        for (MovieFeatures cand : pool.candidates().values()) {
            if (!cand.jaEstreou(hoje)) continue;
            // Bloqueia filmes anunciados/sem estreia efetiva ou obscuros sem nota/votos suficientes
            if ((cand.tmdbRating() == null || cand.tmdbRating() <= 0.0) && cand.nitrateRatingCount() < 3) continue;
            if (cand.voteCount() != null && cand.voteCount() < 25 && cand.nitrateRatingCount() < 3) continue;

            List<FactorBuilder> factorBuilders = new ArrayList<>();

            // 1. Canal Colaborativo (CF Item-Item)
            double sCf = scoreCf(cand, pool.cfHits().get(cand.id()), anchorsById, factorBuilders);

            // 2. Canal Temático / Conteúdo (sim pré-computada + keywords + pares de gênero + década/idioma)
            double sTheme = scoreTheme(cand, profile, positiveHistory, pool.contentHits().get(cand.id()),
                    pool.genreIdf(), anchorsById, factorBuilders);

            // 3. Canal Criador (Diretor)
            double sCreator = scoreDirector(cand, profile, positiveHistory, factorBuilders);

            // 4. Canal Elenco (Atores com retorno decrescente forte)
            double sCast = scoreCast(cand, profile, positiveHistory, factorBuilders);

            // 5. Canal Franquia (inteligência de estado da saga + ordem cronológica)
            double sFranchise = scoreFranchise(cand, profile, pool.franchiseSteps().get(cand.id()), positiveHistory, factorBuilders);

            // 6. Canal Social (vizinhos de gosto): atenua se o filme não tiver nenhum outro elo com o perfil,
            // evitando que blockbusters genéricos populares na comunidade (ex.: Shrek) furem a fila
            double sSocialRaw = scoreSocial(pool.socialHits().get(cand.id()), factorBuilders);
            double sSocial = sSocialRaw;
            boolean hasPersonalAlignment = sCf >= 0.15 || sTheme >= 0.18 || sCreator >= 0.15 || sCast >= 0.15 || sFranchise >= 0.25;
            if (sSocial > 0 && !hasPersonalAlignment) {
                sSocial *= 0.45;
            }

            // 7. Canal Questionário (onboarding)
            String quizMotif = null;
            double sQuiz = 0.0;
            if (hasQuiz) {
                List<String> motivosQuiz = tasteMatcher.motivos(profile.quizPreferences(), cand.toLightweightMovie());
                if (!motivosQuiz.isEmpty()) {
                    quizMotif = motivosQuiz.get(0);
                    sQuiz = 1.0;
                }
            }

            // Combina com redistribuição de peso CF/Social quando indisponíveis (protege filmes de nicho/cold-start)
            double wCf = weights.cf;
            double wSocial = weights.social;
            double wTheme = weights.theme;
            double wCreator = weights.creator;
            double wCast = weights.cast;
            double wFranchise = weights.franchise;
            double wQuiz = hasQuiz ? weights.quiz : 0.0;

            boolean hasCfData = pool.likeCounts().getOrDefault(cand.id(), 0) >= 2 && pool.totalActiveUsers() >= 3;
            double freed = 0.0;
            if (!hasCfData) {
                freed += wCf;
                wCf = 0.0;
            }
            if (pool.socialHits().isEmpty()) {
                freed += wSocial;
                wSocial = 0.0;
            }
            if (!hasQuiz) {
                freed += weights.quiz;
            }
            if (freed > 0) {
                double contentSum = wTheme + wCreator + wCast + wFranchise;
                if (contentSum > 0) {
                    double scale = (contentSum + freed) / contentSum;
                    wTheme *= scale;
                    wCreator *= scale;
                    wCast *= scale;
                    wFranchise *= scale;
                }
            }

            double baseScore = wCf * sCf
                    + wTheme * sTheme
                    + wCreator * sCreator
                    + wCast * sCast
                    + wFranchise * sFranchise
                    + wSocial * sSocial
                    + wQuiz * sQuiz;

            // Bônus suave de convergência multi-sinal (ex.: CF + Diretor ou Temas + Criador concordando)
            int activeChannels = 0;
            if (sCf >= 0.25) activeChannels++;
            if (sTheme >= 0.25) activeChannels++;
            if (sCreator >= 0.25) activeChannels++;
            if (sCast >= 0.22) activeChannels++;
            if (sFranchise >= 0.30) activeChannels++;
            if (sSocial >= 0.25) activeChannels++;
            if (activeChannels >= 2) {
                baseScore *= (1.0 + 0.08 * Math.min(3, activeChannels - 1));
            }

            if (baseScore <= 0.0) continue;

            // Modulador 1: Qualidade bayesiana (TMDB + Nitrate)
            double qMod = cand.qualityModulator();

            // Modulador 2: Penalidade negativa estruturada
            double pNeg = computeNegativePenalty(cand, profile, pool);

            // Modulador 3: Desenviesamento suave de popularidade (evita blockbusters genéricos dominarem)
            double cPop = computePopularityDebias(cand, pool);

            double finalScore = baseScore * qMod * pNeg * cPop;
            if (finalScore < MIN_RELEVANCE_SCORE) continue;

            // Determina faceta do gosto e elegibilidade para serendipidade controlada
            int facetIdx = profile.classifyFacet(cand, pool.genreIdf());
            boolean novelDirector = cand.directorName() != null
                    && !profile.hasSeenDirectorPreNorm(cand.directorId(), cand.directorTmdbId(), cand.normalizedDirectorName())
                    && !profile.isDeclaredFavoriteDirector(cand.directorTmdbId(), cand.directorName());
            boolean novelLead = true;
            List<CastFeature> candCast = cand.cast();
            for (int ci = 0; ci < candCast.size(); ci++) {
                CastFeature c = candCast.get(ci);
                if (c.role() == RoleType.PROTAGONIST
                        && (profile.hasSeenActorPreNorm(c.actorId(), c.actorTmdbId(), c.normalizedName())
                        || profile.isDeclaredFavoriteActor(c.actorTmdbId(), c.actorName()))) {
                    novelLead = false;
                    break;
                }
            }
            boolean novelFranchise = cand.franchiseKey() == null
                    || profile.franchiseAffinity(cand.franchiseKey()) == null;
            boolean serendipityEligible = novelDirector && novelLead && novelFranchise
                    && cand.bayesianQuality() >= 0.52
                    && (sCf >= 0.20 || sTheme >= 0.30 || sSocial >= 0.25);
            double serendipityScore = serendipityEligible
                    ? finalScore * (0.7 + 0.3 * cand.bayesianQuality())
                    : 0.0;

            double socialAttenuation = sSocialRaw > 0.0 ? (sSocial / sSocialRaw) : 1.0;
            applyWeightedContributions(factorBuilders, wCf, wTheme, wCreator, wCast, wFranchise, wSocial * socialAttenuation);
            List<ExplanationFactor> factors = buildExplanationFactors(cand, profile, factorBuilders);
            List<String> legacyReasons = buildLegacyReasons(factors, quizMotif);

            scored.add(new ScoredCandidate(cand, finalScore, facetIdx, serendipityEligible,
                    serendipityScore, quizMotif, legacyReasons, factors));
        }

        scored.sort(Comparator.comparingDouble(ScoredCandidate::score).reversed()
                .thenComparing(s -> s.movie().id(), Comparator.nullsLast(Comparator.naturalOrder())));
        return scored;
    }

    private double scoreCf(MovieFeatures cand,
                           List<AnchorHit> hits,
                           Map<Long, Anchor> anchorsById,
                           List<FactorBuilder> factors) {
        if (hits == null || hits.isEmpty()) return 0.0;
        List<AnchorHit> sorted = new ArrayList<>(hits);
        sorted.sort(Comparator.comparingDouble((AnchorHit h) -> {
            Anchor a = anchorsById.get(h.anchorMovieId());
            return h.similarity() * (a == null ? 0.5 : a.weight());
        }).reversed());

        double sum = 0.0;
        int maxCommon = 0;
        int minStrongCommon = Integer.MAX_VALUE;
        FactorBuilder fb = new FactorBuilder(ConnectionType.CO_LIKED, null, false, null);
        int count = 0;
        for (AnchorHit hit : sorted) {
            Anchor anchor = anchorsById.get(hit.anchorMovieId());
            double anchorW = anchor == null ? 0.5 : anchor.weight();
            double contrib = (hit.similarity() * anchorW) / (1.0 + count * 0.45);
            sum += contrib;
            int common = hit.commonCount();
            if (common > maxCommon) maxCommon = common;
            // Só adiciona como âncora nominal filmes que individualmente atingem o suporte mínimo
            if (anchor != null && common >= RecommendationExplainer.MIN_SUPORTE_CO_LIKED_REFERENCIA) {
                fb.addSource(anchor.movieId(), anchor.features().title(), contrib);
                if (common < minStrongCommon) minStrongCommon = common;
            }
            count++;
        }
        double norm = 1.0 - Math.exp(-1.55 * sum);
        if (norm > 0.05) {
            // Armazena a fração do canal (será multiplicada pelo peso efetivo wCf em applyWeightedContributions)
            fb.totalContribution = norm;
            // supportCount reflete o suporte mínimo garantido das âncoras efetivamente expostas (ou maxCommon se nenhuma atingiu o piso)
            fb.supportCount = fb.sources.isEmpty() ? maxCommon : minStrongCommon;
            factors.add(fb);
        }
        return norm;
    }

    private double scoreTheme(MovieFeatures cand,
                              UserTasteProfile profile,
                              List<MovieInteraction> positiveHistory,
                              List<AnchorHit> contentHits,
                              Map<String, Double> genreIdf,
                              Map<Long, Anchor> anchorsById,
                              List<FactorBuilder> factors) {
        // 2a. Similaridade pré-computada de conteúdo com âncoras
        double anchorContent = 0.0;
        Anchor bestContentAnchor = null;
        if (contentHits != null && !contentHits.isEmpty()) {
            List<AnchorHit> sorted = new ArrayList<>(contentHits);
            sorted.sort(Comparator.comparingDouble((AnchorHit h) -> {
                Anchor a = anchorsById.get(h.anchorMovieId());
                return h.similarity() * (a == null ? 0.5 : a.weight());
            }).reversed());
            int i = 0;
            for (AnchorHit h : sorted) {
                Anchor a = anchorsById.get(h.anchorMovieId());
                double w = a == null ? 0.5 : a.weight();
                anchorContent += (h.similarity() * w) / (1.0 + i * 0.55);
                if (bestContentAnchor == null && a != null) bestContentAnchor = a;
                i++;
            }
        }

        // 2b. Keywords temáticas em comum com o perfil completo do usuário (sem ruído geográfico/técnico)
        double kwSum = 0.0;
        String bestKwRaw = null;
        String bestKwTranslated = null;
        double bestKwScore = 0.0;
        for (IdName kw : cand.keywords()) {
            if (KeywordTranslator.isNoise(kw.name())) continue;
            double aff = profile.keywordAffinityNormalized(kw.normalizedName());
            if (aff > 0.10) {
                kwSum += aff;
                String translated = KeywordTranslator.translateForExplanation(kw.name());
                if (translated != null && aff > bestKwScore) {
                    bestKwScore = aff;
                    bestKwRaw = kw.normalizedName();
                    bestKwTranslated = translated;
                }
            }
        }
        double kwNorm = 1.0 - Math.exp(-1.25 * kwSum);
        if (kwNorm > 0.12 && bestKwTranslated != null) {
            FactorBuilder fb = new FactorBuilder(ConnectionType.KEYWORD_THEME, bestKwTranslated, false, null);
            // Fração real desta única keyword dentro do canal temático (não herda 100% da soma de todas as keywords)
            double singleKwShare = kwSum > 0.0 ? (bestKwScore / kwSum) : 1.0;
            fb.totalContribution = kwNorm * 0.34 * singleKwShare;
            addMatchingHistoryByKeyword(fb, bestKwRaw, positiveHistory);
            // Nunca atribui a keyword a bestContentAnchor quando nenhum filme do histórico a possui
            fb.supportCount = fb.sources.size();
            factors.add(fb);
        }

        // 2c. Pares de gênero + gêneros ponderados por IDF
        double pairScore = 0.0;
        for (String pair : cand.genrePairs()) {
            double aff = profile.genrePairAffinity(pair);
            if (aff > 0.08) pairScore += aff;
        }
        double genreScore = 0.0;
        String bestGenre = null;
        double bestGenreContrib = 0.0;
        for (IdName g : cand.genres()) {
            String normG = g.normalizedName();
            double aff = profile.genreAffinityNormalized(normG);
            double idf = genreIdf == null ? 0.6 : genreIdf.getOrDefault(normG, 0.6);
            if (aff > 0.05) {
                double c = aff * idf;
                genreScore += c;
                if (c > bestGenreContrib) {
                    bestGenreContrib = c;
                    bestGenre = g.name();
                }
            }
        }
        double genreCombined = 1.0 - Math.exp(-1.10 * (0.60 * pairScore + 0.40 * genreScore));
        double genreChannelShare = cand.keywords().isEmpty() ? 0.42 : 0.24;
        boolean emittedGenre = false;
        if (genreCombined > 0.12 && bestGenre != null) {
            FactorBuilder fb = new FactorBuilder(ConnectionType.GENRE, bestGenre, false, null);
            fb.totalContribution = genreCombined * genreChannelShare;
            addMatchingHistoryByGenre(fb, bestGenre, positiveHistory);
            fb.supportCount = fb.sources.size();
            factors.add(fb);
            emittedGenre = true;
        }

        // 2d. Década e cinema mundial / idioma
        double contextBonus = 0.0;
        double decAff = profile.decadeAffinity(cand.decade());
        if (decAff > 0.15) contextBonus += 0.12 * decAff;
        if (cand.originalLanguage() != null && !cand.originalLanguage().equalsIgnoreCase("en")) {
            double langAff = profile.languageAffinity(cand.originalLanguage());
            if (langAff > 0.15) contextBonus += 0.16 * langAff;
        }

        double contentSimNorm = 1.0 - Math.exp(-1.20 * anchorContent);
        double combined = Math.min(1.0,
                0.42 * contentSimNorm + 0.34 * kwNorm + 0.24 * genreCombined + contextBonus);

        // Quando o catálogo ainda não tem keywords, redistribui o peso de keywords entre contentSim e genreCombined
        if (cand.keywords().isEmpty()) {
            combined = Math.min(1.0, 0.58 * contentSimNorm + 0.42 * genreCombined + contextBonus);
        }

        // Garante fator explicativo real quando a similaridade temática/estrutural foi relevante
        if (!emittedGenre && bestKwTranslated == null && combined >= 0.15 && bestGenre != null) {
            FactorBuilder fb = new FactorBuilder(ConnectionType.GENRE, bestGenre, false, null);
            fb.totalContribution = combined * genreChannelShare;
            addMatchingHistoryByGenre(fb, bestGenre, positiveHistory);
            fb.supportCount = fb.sources.size();
            factors.add(fb);
        }
        return combined;
    }

    private double scoreDirector(MovieFeatures cand,
                                 UserTasteProfile profile,
                                 List<MovieInteraction> positiveHistory,
                                 List<FactorBuilder> factors) {
        if (cand.directorName() == null || cand.directorName().isBlank()) return 0.0;
        double aff = profile.directorAffinity(cand.directorId(), cand.directorTmdbId(), cand.directorName(), cand);
        if (aff <= 0.08) return 0.0;

        boolean declared = profile.isDeclaredFavoriteDirector(cand.directorTmdbId(), cand.directorName());
        FactorBuilder fb = new FactorBuilder(ConnectionType.DIRECTOR, cand.directorName(), declared, null);
        fb.totalContribution = Math.min(1.0, aff);
        String candKey = cand.directorCanonicalKey();
        // Busca em todo o histórico positivo (não só nas 24 âncoras) para nunca perder o filme real do diretor
        for (MovieInteraction mi : positiveHistory) {
            MovieFeatures mf = mi.features();
            if (candKey != null && candKey.equals(mf.directorCanonicalKey())) {
                fb.addSource(mi.movieId(), mf.title(), mi.combinedWeight());
            } else if (mf.directorName() != null && mf.directorName().equalsIgnoreCase(cand.directorName())) {
                fb.addSource(mi.movieId(), mf.title(), mi.combinedWeight());
            }
            if (fb.sources.size() >= 4) break;
        }
        fb.supportCount = fb.sources.size();
        factors.add(fb);
        return Math.min(1.0, aff);
    }

    private double scoreCast(MovieFeatures cand,
                             UserTasteProfile profile,
                             List<MovieInteraction> positiveHistory,
                             List<FactorBuilder> factors) {
        if (cand.cast().isEmpty()) return 0.0;
        List<CastScore> matched = new ArrayList<>();
        for (CastFeature c : cand.cast()) {
            double aff = profile.actorAffinity(c, cand);
            if (aff > 0.08) {
                matched.add(new CastScore(c, aff));
            }
        }
        if (matched.isEmpty()) return 0.0;
        matched.sort(Comparator.comparingDouble(CastScore::affinity).reversed());

        double total = 0.0;
        List<FactorBuilder> actorBuilders = new ArrayList<>(2);
        for (int i = 0; i < matched.size(); i++) {
            CastScore cs = matched.get(i);
            // Retorno decrescente forte: evita filmes com 3 atores coadjuvantes dominarem tudo
            double effective = cs.affinity() / (1.0 + i * 0.85);
            total += effective;

            if (i < 2) {
                boolean declared = profile.isDeclaredFavoriteActor(cs.cast().actorTmdbId(), cs.cast().actorName());
                FactorBuilder fb = new FactorBuilder(ConnectionType.ACTOR, cs.cast().actorName(),
                        declared, cs.cast().role());
                fb.totalContribution = effective;
                String key = cs.cast().canonicalKey();
                String normActor = cs.cast().normalizedName();
                // Busca em todo o histórico positivo para sempre atribuir filmes reais do ator (sem alocar Stream)
                for (int hi = 0; hi < positiveHistory.size(); hi++) {
                    MovieInteraction mi = positiveHistory.get(hi);
                    List<CastFeature> histCast = mi.features().cast();
                    boolean match = false;
                    for (int cj = 0; cj < histCast.size(); cj++) {
                        CastFeature ac = histCast.get(cj);
                        if (ac.canonicalKey().equals(key) || ac.normalizedName().equals(normActor)) {
                            match = true;
                            break;
                        }
                    }
                    if (match) {
                        fb.addSource(mi.movieId(), mi.features().title(), mi.combinedWeight());
                        if (fb.sources.size() >= 4) break;
                    }
                }
                fb.supportCount = fb.sources.size();
                actorBuilders.add(fb);
                factors.add(fb);
            }
        }
        double capped = Math.min(1.0, total);
        if (total > 0.0) {
            for (FactorBuilder fb : actorBuilders) {
                fb.totalContribution = capped * (fb.totalContribution / total);
            }
        }
        return capped;
    }

    private double scoreFranchise(MovieFeatures cand,
                                  UserTasteProfile profile,
                                  Integer step,
                                  List<MovieInteraction> positiveHistory,
                                  List<FactorBuilder> factors) {
        String fKey = cand.franchiseKey();
        if (fKey == null) return 0.0;
        FranchiseAffinity fa = profile.franchiseAffinity(fKey);
        if (fa == null) return 0.0;

        double base = switch (fa.status()) {
            case FAN -> 0.82 + 0.15 * Math.min(1.0, fa.meanSignal());
            case SINGLE_POSITIVE -> 0.50 + 0.15 * Math.min(1.0, fa.meanSignal());
            case SELECTIVE, NEUTRAL, REJECTED -> 0.0;
        };
        if (base <= 0.0) return 0.0;

        // Prioriza fortemente o próximo capítulo cronológico não visto (step == 1)
        if (step != null) {
            if (step == 1) base = Math.min(1.0, base * 1.08);
            else if (step == 2) base *= 0.82;
            else base *= 0.55;
        }

        double capped = Math.min(1.0, base);
        FactorBuilder fb = new FactorBuilder(ConnectionType.FRANCHISE, cand.franchiseName(), false, null);
        fb.totalContribution = capped;
        fb.supportCount = fa.positiveMovieIds().size();
        fb.chronology = computeFranchiseChronology(cand, fa, positiveHistory);
        for (int i = 0; i < fa.positiveMovieIds().size(); i++) {
            // Preserva subtítulos de capítulos da mesma franquia (ex.: "Guerra nas Estrelas: O Império Contra-Ataca")
            fb.addExactSource(fa.positiveMovieIds().get(i), fa.positiveTitles().get(i));
        }
        factors.add(fb);
        return capped;
    }

    private static Chronology computeFranchiseChronology(MovieFeatures cand,
                                                         FranchiseAffinity fa,
                                                         List<MovieInteraction> positiveHistory) {
        Integer candYear = cand.releaseYear();
        LocalDate candDate = cand.releaseDate();
        if (candYear == null && candDate == null) return Chronology.UNKNOWN;
        boolean hasEarlierSeen = false;
        boolean hasLaterSeen = false;
        for (Long seenId : fa.positiveMovieIds()) {
            MovieFeatures seen = null;
            for (MovieInteraction mi : positiveHistory) {
                if (seenId.equals(mi.movieId())) {
                    seen = mi.features();
                    break;
                }
            }
            if (seen == null) continue;
            int cmp = compareRelease(candDate, candYear, seen.releaseDate(), seen.releaseYear());
            if (cmp > 0) hasEarlierSeen = true;      // candidato é posterior a um visto
            else if (cmp < 0) hasLaterSeen = true;   // candidato é anterior a um visto
        }
        if (hasLaterSeen && !hasEarlierSeen) return Chronology.BEFORE;
        if (hasEarlierSeen && !hasLaterSeen) return Chronology.AFTER;
        if (hasEarlierSeen && hasLaterSeen) return Chronology.BETWEEN;
        return Chronology.UNKNOWN;
    }

    private static int compareRelease(LocalDate d1, Integer y1, LocalDate d2, Integer y2) {
        if (d1 != null && d2 != null) return d1.compareTo(d2);
        int year1 = y1 != null ? y1 : (d1 != null ? d1.getYear() : 0);
        int year2 = y2 != null ? y2 : (d2 != null ? d2.getYear() : 0);
        if (year1 == 0 || year2 == 0) return 0;
        return Integer.compare(year1, year2);
    }

    private double scoreSocial(SocialHit hit, List<FactorBuilder> factors) {
        if (hit == null || hit.score() <= 0.0) return 0.0;
        double norm = Math.min(1.0, hit.score());
        if (norm > 0.15) {
            FactorBuilder fb = new FactorBuilder(ConnectionType.TASTE_NEIGHBORS, null, false, null);
            fb.totalContribution = norm;
            fb.supportCount = hit.neighborCount();
            factors.add(fb);
        }
        return norm;
    }

    /**
     * Penalidade negativa estruturada em [0.15, 1.0]:
     * 1. Similaridade (CF + estrutural sem gênero solto) com filmes rejeitados (nota baixa);
     * 2. Aversões aprendidas no perfil (diretor, ator principal, franquia, keywords, pares de gênero);
     * 3. Similaridade mais branda com filmes dispensados ("não tenho interesse").
     */
    private double computeNegativePenalty(MovieFeatures cand, UserTasteProfile profile, CandidatePool pool) {
        double rejectedSim = pool.negCfSimilarity().getOrDefault(cand.id(), 0.0);

        // Similaridade estrutural direta com filmes fortemente rejeitados (excluindo gênero amplo).
        // Se o candidato tem um diretor distinto fortemente apreciado pelo usuário (ex.: Scorsese vs. Jon Avnet),
        // uma rejeição causada apenas por coincidência de ator é atenuada.
        double candDirAff = cand.directorName() == null ? 0.0
                : profile.directorAffinity(cand.directorId(), cand.directorTmdbId(), cand.directorName(), cand);
        for (MovieInteraction rej : profile.rejectedAnchors()) {
            double sim = nonGenreStructuralSimilarity(cand, rej.features());
            if (sim > 0.0) {
                boolean sameDirector = cand.directorCanonicalKey() != null
                        && cand.directorCanonicalKey().equals(rej.features().directorCanonicalKey());
                if (!sameDirector && candDirAff >= 0.30) {
                    sim *= 0.35;
                }
                rejectedSim += sim * rej.combinedWeight();
            }
        }

        // Aversões aprendidas por entidade (afinidades claramente negativas no histórico)
        double aversion = 0.0;
        if (cand.directorName() != null) {
            double dAff = profile.directorAffinity(cand.directorId(), cand.directorTmdbId(), cand.directorName(), cand);
            if (dAff < -0.22) aversion += (-dAff) * 1.10;
        }
        for (CastFeature c : cand.cast()) {
            if (c.role() == RoleType.PROTAGONIST) {
                double aAff = profile.actorAffinity(c, cand);
                if (aAff < -0.25) aversion += (-aAff) * 0.70;
            }
        }
        if (cand.franchiseKey() != null) {
            FranchiseAffinity fa = profile.franchiseAffinity(cand.franchiseKey());
            if (fa != null && fa.status() == FranchiseStatus.REJECTED) {
                aversion += 0.95;
            }
        }
        // Aversão consistente a keywords/subgêneros específicos (ex.: terror sobrenatural rejeitado 4 vezes)
        double kwAversion = 0.0;
        for (IdName kw : cand.keywords()) {
            if (KeywordTranslator.isNoise(kw.name())) continue;
            double kAff = profile.keywordAffinityNormalized(kw.normalizedName());
            if (kAff < -0.28) kwAversion += (-kAff) * 0.45;
        }
        double pairAversion = 0.0;
        for (String pair : cand.genrePairs()) {
            double pAff = profile.genrePairAffinity(pair);
            if (pAff < -0.32) pairAversion += (-pAff) * 0.40;
        }
        aversion += Math.min(0.85, kwAversion + pairAversion);

        // Dispensados ("não tenho interesse"): peso menor que nota 1 estrela
        double dismissedSim = pool.negDismissedSimilarity().getOrDefault(cand.id(), 0.0);
        for (MovieFeatures dis : profile.dismissedAnchors()) {
            double sim = nonGenreStructuralSimilarity(cand, dis);
            if (sim > 0.0) dismissedSim += sim * 0.55;
        }

        double exponent = ALPHA_REJECTED_SIM * Math.min(2.0, rejectedSim)
                + ALPHA_ENTITY_AVERSION * Math.min(2.0, aversion)
                + ALPHA_DISMISSED_SIM * Math.min(1.5, dismissedSim);
        return Math.max(0.15, Math.exp(-exponent));
    }

    /** Similaridade estrutural sem gênero amplo (diretor, franquia, elenco principal e keywords específicas). */
    private static double nonGenreStructuralSimilarity(MovieFeatures a, MovieFeatures b) {
        if (a == null || b == null) return 0.0;
        double sim = 0.0;
        if (a.franchiseKey() != null && a.franchiseKey().equals(b.franchiseKey())) sim += 0.65;
        if (a.directorCanonicalKey() != null && a.directorCanonicalKey().equals(b.directorCanonicalKey())) sim += 0.55;
        double actorOverlap = 0.0;
        for (CastFeature ca : a.cast()) {
            for (CastFeature cb : b.cast()) {
                if (ca.canonicalKey().equals(cb.canonicalKey())) {
                    actorOverlap += 0.28 * Math.min(ca.role().getRelevance(), cb.role().getRelevance());
                    break;
                }
            }
        }
        sim += Math.min(0.36, actorOverlap);
        return Math.min(1.0, sim);
    }

    /**
     * Desenviesamento suave de popularidade em [0.85, 1.0]:
     * filmes extremamente ubíquos no Nitrate perdem um pouco de vantagem gratuita para
     * abrir espaço a descobertas sob medida.
     */
    private static double computePopularityDebias(MovieFeatures cand, CandidatePool pool) {
        int likes = pool.likeCounts().getOrDefault(cand.id(), cand.nitrateLikeCount());
        int totalUsers = Math.max(10, pool.totalActiveUsers());
        double ratio = (double) likes / totalUsers;
        if (ratio <= 0.12) return 1.0;
        // Só atenua filmes curtidos por uma fração enorme de toda a base
        return Math.max(0.85, 1.0 - 0.25 * (ratio - 0.12));
    }

    private void addMatchingHistoryByGenre(FactorBuilder fb, String genreName, List<MovieInteraction> positiveHistory) {
        String norm = MovieFeatures.normalize(genreName);
        for (int hi = 0; hi < positiveHistory.size(); hi++) {
            MovieInteraction mi = positiveHistory.get(hi);
            List<IdName> gs = mi.features().genres();
            for (int gj = 0; gj < gs.size(); gj++) {
                if (gs.get(gj).normalizedName().equals(norm)) {
                    fb.addSource(mi.movieId(), mi.features().title(), mi.combinedWeight());
                    break;
                }
            }
            if (fb.sources.size() >= 4) break;
        }
    }

    private void addMatchingHistoryByKeyword(FactorBuilder fb, String normKw, List<MovieInteraction> positiveHistory) {
        for (int hi = 0; hi < positiveHistory.size(); hi++) {
            MovieInteraction mi = positiveHistory.get(hi);
            List<IdName> kws = mi.features().keywords();
            for (int kj = 0; kj < kws.size(); kj++) {
                if (kws.get(kj).normalizedName().equals(normKw)) {
                    fb.addSource(mi.movieId(), mi.features().title(), mi.combinedWeight());
                    break;
                }
            }
            if (fb.sources.size() >= 4) break;
        }
    }

    /**
     * Converte a fração bruta de cada fator na sua contribuição real ponderada dentro do baseScore,
     * respeitando pesos dinâmicos, redistribuição de canais indisponíveis e atenuação social.
     */
    private static void applyWeightedContributions(List<FactorBuilder> builders,
                                                   double wCf,
                                                   double wTheme,
                                                   double wCreator,
                                                   double wCast,
                                                   double wFranchise,
                                                   double wSocialEffective) {
        for (FactorBuilder fb : builders) {
            double weight = switch (fb.type) {
                case CO_LIKED -> wCf;
                case KEYWORD_THEME, GENRE -> wTheme;
                case DIRECTOR -> wCreator;
                case ACTOR -> wCast;
                case FRANCHISE -> wFranchise;
                case TASTE_NEIGHBORS -> wSocialEffective;
            };
            fb.totalContribution *= weight;
        }
    }

    private static List<ExplanationFactor> buildExplanationFactors(MovieFeatures cand,
                                                                   UserTasteProfile profile,
                                                                   List<FactorBuilder> builders) {
        builders.sort(Comparator.comparingDouble((FactorBuilder f) -> f.totalContribution).reversed()
                .thenComparing(f -> f.type));
        List<ExplanationFactor> factors = new ArrayList<>(Math.min(6, builders.size()));
        for (int i = 0; i < Math.min(6, builders.size()); i++) {
            FactorBuilder fb = builders.get(i);
            if (fb.totalContribution <= 0.005) continue;
            // Nunca inventa um filme de origem não relacionado: só mantém fontes reais daquele fator
            List<Long> srcIds = new ArrayList<>(fb.sources.keySet());
            List<String> srcTitles = new ArrayList<>(fb.sources.values());
            factors.add(new ExplanationFactor(
                    fb.type,
                    fb.attribute,
                    fb.totalContribution,
                    List.copyOf(srcIds),
                    List.copyOf(srcTitles),
                    fb.favoriteDeclared,
                    fb.actorRole,
                    fb.supportCount,
                    fb.chronology
            ));
        }
        return factors;
    }

    private static List<String> buildLegacyReasons(List<ExplanationFactor> factors, String quizMotif) {
        List<String> reasons = new ArrayList<>();
        if (quizMotif != null) {
            reasons.add("combina com o que você curte: " + quizMotif);
        }
        for (int i = 0; i < Math.min(3, factors.size()); i++) {
            ExplanationFactor f = factors.get(i);
            boolean temOrigens = f.sourceTitles() != null && !f.sourceTitles().isEmpty();
            String origens = formatTitles(f.sourceTitles());
            String line = switch (f.type()) {
                case DIRECTOR -> "mesmo diretor (" + f.attribute() + "), como em " + origens;
                case ACTOR -> "elenco em comum: " + f.attribute() + ", como em " + origens;
                case FRANCHISE -> "mesma franquia: " + f.attribute() + ", como em " + origens;
                case GENRE -> "mesmo gênero: " + f.attribute() + ", como em " + origens;
                case CO_LIKED -> (temOrigens && f.supportCount() >= RecommendationExplainer.MIN_SUPORTE_CO_LIKED_REFERENCIA)
                        ? "quem curtiu " + origens + " também curtiu"
                        : "bem avaliado por perfis com gosto parecido com o seu";
                case KEYWORD_THEME -> "tema em comum: " + f.attribute() + ", como em " + origens;
                case TASTE_NEIGHBORS -> "muito bem avaliado por quem tem gosto parecido com o seu";
            };
            reasons.add(line);
        }
        return reasons;
    }

    private static String shortTitle(String titulo) {
        if (titulo == null) return "";
        // Mantém títulos e subtítulos relevantes intactos (só encurta subtítulos realmente longos)
        if (titulo.length() <= 45) return titulo;
        int corte = titulo.indexOf(": ");
        return corte >= 4 ? titulo.substring(0, corte) : titulo;
    }

    private static String formatTitles(List<String> titles) {
        if (titles == null || titles.isEmpty()) return "seu histórico";
        if (titles.size() == 1) return titles.get(0);
        if (titles.size() == 2) return titles.get(0) + " e " + titles.get(1);
        return titles.get(0) + ", " + titles.get(1) + " e mais " + (titles.size() - 2);
    }

    private record Weights(double cf, double theme, double creator, double cast,
                           double franchise, double social, double quiz) {}

    private static Weights weightsFor(UserTasteProfile profile) {
        int pos = profile.positiveMoviesCount();
        if (pos < 5) {
            return new Weights(0.08, 0.24, 0.16, 0.10, 0.07, 0.05, 0.30);
        }
        if (pos < 25) {
            return new Weights(0.24, 0.28, 0.18, 0.10, 0.08, 0.08, 0.04);
        }
        return new Weights(0.32, 0.28, 0.16, 0.08, 0.06, 0.10, 0.00);
    }

    private record CastScore(CastFeature cast, double affinity) {}

    private static final class FactorBuilder {
        final ConnectionType type;
        final String attribute;
        final boolean favoriteDeclared;
        final RoleType actorRole;
        double totalContribution;
        int supportCount;
        Chronology chronology = Chronology.UNKNOWN;
        final LinkedHashMap<Long, String> sources = new LinkedHashMap<>();

        FactorBuilder(ConnectionType type, String attribute, boolean favoriteDeclared, RoleType actorRole) {
            this.type = type;
            this.attribute = attribute;
            this.favoriteDeclared = favoriteDeclared;
            this.actorRole = actorRole;
        }

        void addSource(Long movieId, String title, double weight) {
            if (movieId == null || title == null || sources.size() >= 4) return;
            sources.putIfAbsent(movieId, shortTitle(title));
        }

        void addExactSource(Long movieId, String title) {
            if (movieId == null || title == null || sources.size() >= 4) return;
            sources.putIfAbsent(movieId, title.trim());
        }
    }
}
