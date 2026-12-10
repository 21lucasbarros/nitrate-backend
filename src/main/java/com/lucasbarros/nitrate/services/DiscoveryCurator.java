package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.entities.DiscoveryPoolEntry;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lógica pura de pontuação, classificação, filtro anti-obviedade e composição diversa
 * da seção "Descubra algo novo". Separada do acesso a banco/APIs para ser determinística e testável.
 */
public final class DiscoveryCurator {

    public static final String TAB_ALL = "all";
    public static final String TAB_TRENDING = "trending";
    public static final String TAB_ACCLAIMED = "acclaimed";
    public static final String TAB_WORLD = "world";
    public static final String TAB_GEMS = "gems";

    private static final int TAMANHO_VITRINE = 10; // 1 destaque + 9 na grade (o front exibe 6 e usa a folga para filtrar recomendados/dispensados sem cascata)
    private static final int MAX_MESMO_GENERO = 2;
    private static final int MAX_MESMO_DIRETOR = 1;
    private static final int MAX_FRANQUIA_NA_CURADORIA = 1;

    private static final Map<Integer, String> GENEROS_TMDB = Map.ofEntries(
            Map.entry(28, "Ação"),
            Map.entry(12, "Aventura"),
            Map.entry(16, "Animação"),
            Map.entry(35, "Comédia"),
            Map.entry(80, "Crime"),
            Map.entry(99, "Documentário"),
            Map.entry(18, "Drama"),
            Map.entry(10751, "Família"),
            Map.entry(14, "Fantasia"),
            Map.entry(36, "História"),
            Map.entry(27, "Terror"),
            Map.entry(10402, "Música"),
            Map.entry(9648, "Mistério"),
            Map.entry(10749, "Romance"),
            Map.entry(878, "Ficção científica"),
            Map.entry(10770, "Cinema TV"),
            Map.entry(53, "Thriller"),
            Map.entry(10752, "Guerra"),
            Map.entry(37, "Faroeste")
    );

    private static final Map<String, String> ORIGENS_POR_IDIOMA = Map.ofEntries(
            Map.entry("pt", "Cinema brasileiro"),
            Map.entry("ko", "Coreia do Sul"),
            Map.entry("ja", "Japão"),
            Map.entry("fr", "França"),
            Map.entry("es", "Cinema hispânico"),
            Map.entry("it", "Itália"),
            Map.entry("de", "Alemanha"),
            Map.entry("fa", "Irã"),
            Map.entry("zh", "China"),
            Map.entry("cn", "Hong Kong"),
            Map.entry("hi", "Índia"),
            Map.entry("sv", "Suécia"),
            Map.entry("da", "Dinamarca"),
            Map.entry("no", "Noruega"),
            Map.entry("pl", "Polônia"),
            Map.entry("tr", "Turquia"),
            Map.entry("el", "Grécia"),
            Map.entry("th", "Tailândia"),
            Map.entry("ro", "Romênia"),
            Map.entry("ru", "Rússia"),
            Map.entry("ar", "Cinema árabe"),
            Map.entry("id", "Indonésia")
    );

    private DiscoveryCurator() {}

    public static String normalizarTab(String tab) {
        if (tab == null || tab.isBlank()) return TAB_ALL;
        return switch (tab.trim().toLowerCase(Locale.ROOT)) {
            case TAB_TRENDING, TAB_ACCLAIMED, TAB_WORLD, TAB_GEMS -> tab.trim().toLowerCase(Locale.ROOT);
            default -> TAB_ALL;
        };
    }

    public static List<String> nomesDeGeneros(List<Integer> genreIds) {
        if (genreIds == null || genreIds.isEmpty()) return List.of();
        List<String> nomes = new ArrayList<>();
        for (Integer id : genreIds) {
            String nome = GENEROS_TMDB.get(id);
            if (nome != null && !nomes.contains(nome)) nomes.add(nome);
        }
        return nomes;
    }

    public static String rotuloDeOrigem(String originalLanguage) {
        if (originalLanguage == null || originalLanguage.isBlank() || "en".equalsIgnoreCase(originalLanguage)) {
            return null;
        }
        return ORIGENS_POR_IDIOMA.get(originalLanguage.toLowerCase(Locale.ROOT));
    }

    /** filtro de piso: precisa já ter estreado, ter pôster e passar no critério mínimo de qualidade */
    public static boolean elegivel(DiscoveryPoolEntry e, LocalDate hoje) {
        if (e == null || e.getTmdbId() == null) return false;
        if (e.getTitle() == null || e.getTitle().isBlank()) return false;
        if (e.getPosterPath() == null || e.getPosterPath().isBlank()) return false;

        // somente títulos já lançados
        if (e.getReleaseDate() != null) {
            if (e.getReleaseDate().isAfter(hoje)) return false;
        } else if (e.getReleaseYear() == null || e.getReleaseYear() > hoje.getYear()) {
            return false;
        }

        double nota = e.getTmdbRating() == null ? 0.0 : e.getTmdbRating();
        long diasDesdeEstreia = diasDesdeLancamento(e, hoje);
        boolean estreiaMuitoRecente = e.isInTheatersBr() && diasDesdeEstreia <= 60;

        if (estreiaMuitoRecente) {
            if (nota < 6.2 || e.getVoteCount() < 25) return false;
        } else {
            if (nota < 6.6 || e.getVoteCount() < 80) return false;
        }

        // se a crítica do Rotten Tomatoes rejeitou forte e o público também não salvou, fica fora
        if (e.getRtCritics() != null && e.getRtCritics() < 58
                && (e.getRtAudience() == null || e.getRtAudience() < 70)) {
            return false;
        }
        return true;
    }

    /** score composto: qualidade (35%) + hype/momentum (30%) + recência (20%) + novidade/anti-obviedade (15%) */
    public static double calcularScore(DiscoveryPoolEntry e, LocalDate hoje, boolean pertenceAFranquia) {
        double nota = e.getTmdbRating() == null ? 6.5 : e.getTmdbRating();
        int votos = Math.max(0, e.getVoteCount());

        // 1. Qualidade bayesiana (evita distorção de filmes com poucos votos) + crítica + comunidade
        double bayes = (votos * nota + 150.0 * 6.8) / (votos + 150.0);
        double qualidade = clamp01((bayes - 6.2) / 2.3);
        if (e.getRtCritics() != null) {
            double rt = clamp01((e.getRtCritics() - 55.0) / 45.0);
            qualidade = 0.62 * qualidade + 0.38 * rt;
            if (e.getRtCritics() >= 82 && e.getRtAudience() != null && e.getRtAudience() >= 78) {
                qualidade = Math.min(1.0, qualidade + 0.08); // consenso crítica + público
            }
        }
        if (e.getNitrateRating() != null && e.getNitrateRating() >= 3.8) {
            qualidade = Math.min(1.0, qualidade + 0.08 * clamp01((e.getNitrateRating() - 3.6) / 1.4));
        }
        if (e.isInOfficialList()) {
            qualidade = Math.min(1.0, qualidade + 0.10);
        }

        // 2. Hype & Momentum (múltiplas fontes concordando amplificam o sinal)
        int fontesHype = 0;
        double hype = 0.0;
        if (e.isTrendingTmdb()) { hype += 0.35; fontesHype++; }
        if (e.isTrendingTrakt()) { hype += 0.35; fontesHype++; }
        if (e.isInTheatersBr()) { hype += 0.24; fontesHype++; }
        if (e.getNitrateRecentCount() >= 2) { hype += 0.24; fontesHype++; }
        if (fontesHype >= 2) hype += 0.14;
        hype += 0.14 * clamp01(Math.log1p(Math.max(0.0, e.getPopularity())) / Math.log1p(300.0));
        hype = clamp01(hype);

        // 3. Recência (prioriza lançamentos atuais sem matar boas joias anteriores)
        long dias = diasDesdeLancamento(e, hoje);
        double recencia;
        if (dias <= 90) recencia = 1.0;
        else if (dias <= 365) recencia = 0.86;
        else if (dias <= 730) recencia = 0.64;
        else if (dias <= 1460) recencia = 0.42;
        else recencia = 0.24;

        // 4. Fator de descoberta (zona doce: filmes bons ainda não hiper-saturados)
        double novidade;
        if (votos >= 120 && votos <= 4500) {
            novidade = 1.0;
        } else if (dias <= 120 && votos < 2000) {
            novidade = 0.95;
        } else if (votos <= 9000) {
            novidade = 0.68;
        } else {
            novidade = 0.30;
        }
        if (ehInternacional(e)) {
            novidade = Math.min(1.0, novidade + 0.12);
        }

        double score = 0.35 * qualidade + 0.30 * hype + 0.20 * recencia + 0.15 * novidade;

        // Joias escondidas de anos anteriores compensam a menor recência quando têm qualidade excepcional
        if (ehJoia(e, hoje)) {
            score += 0.14 * qualidade;
        }

        // Penalidade anti-obviedade: evita blockbusters/clássicos que todo mundo já conhece dominarem a vitrine
        if (votos > 15_000) {
            score *= 0.56;
        } else if (votos > 8_500 && dias > 180) {
            score *= 0.74;
        }
        if (pertenceAFranquia && dias > 90) {
            score *= 0.80;
        } else if (pertenceAFranquia) {
            score *= 0.90;
        }

        return Math.round(score * 10_000.0) / 10_000.0;
    }

    public static String classificarCategoria(DiscoveryPoolEntry e, LocalDate hoje) {
        if (ehJoia(e, hoje)) return TAB_GEMS;
        if (ehInternacional(e) && diasDesdeLancamento(e, hoje) <= 1460) return TAB_WORLD;
        if (ehEmAlta(e, hoje)) return TAB_TRENDING;
        return TAB_ACCLAIMED;
    }

    public static boolean correspondeATab(DiscoveryPoolEntry e, String tab, LocalDate hoje) {
        return switch (normalizarTab(tab)) {
            case TAB_TRENDING -> ehEmAlta(e, hoje);
            case TAB_ACCLAIMED -> ehAclamado(e);
            case TAB_WORLD -> ehInternacional(e);
            case TAB_GEMS -> ehJoia(e, hoje);
            default -> true;
        };
    }

    public static boolean ehEmAlta(DiscoveryPoolEntry e, LocalDate hoje) {
        long dias = diasDesdeLancamento(e, hoje);
        return dias <= 540 && (e.isTrendingTmdb() || e.isTrendingTrakt() || e.isInTheatersBr() || e.getNitrateRecentCount() >= 2);
    }

    public static boolean ehAclamado(DiscoveryPoolEntry e) {
        double nota = e.getTmdbRating() == null ? 0.0 : e.getTmdbRating();
        return (e.getRtCritics() != null && e.getRtCritics() >= 80)
                || nota >= 7.4
                || e.isInOfficialList()
                || (e.getNitrateRating() != null && e.getNitrateRating() >= 4.0);
    }

    public static boolean ehInternacional(DiscoveryPoolEntry e) {
        return e.getOriginalLanguage() != null
                && !e.getOriginalLanguage().isBlank()
                && !"en".equalsIgnoreCase(e.getOriginalLanguage());
    }

    public static boolean ehJoia(DiscoveryPoolEntry e, LocalDate hoje) {
        long dias = diasDesdeLancamento(e, hoje);
        double nota = e.getTmdbRating() == null ? 0.0 : e.getTmdbRating();
        boolean qualidadeAlta = nota >= 7.4 || (e.getRtCritics() != null && e.getRtCritics() >= 84);
        return dias > 730 && qualidadeAlta && e.getVoteCount() <= 5500;
    }

    /** linha editorial curta explicando por que o filme merece atenção */
    public static String gerarMotivo(DiscoveryPoolEntry e, LocalDate hoje) {
        if (e.isInTheatersBr() && diasDesdeLancamento(e, hoje) <= 90) {
            return "Em cartaz nos cinemas";
        }
        if (e.getRtCritics() != null && e.getRtCritics() >= 88 && diasDesdeLancamento(e, hoje) <= 540) {
            return e.getRtCritics() + "% na crítica";
        }
        if (e.isTrendingTmdb() && e.isTrendingTrakt()) {
            return "Todo mundo comentando";
        }
        if (ehJoia(e, hoje)) {
            return e.getReleaseYear() != null ? "Joia de " + e.getReleaseYear() : "Joia fora do radar";
        }
        if (e.isInOfficialList()) {
            return "Curadoria Nitrate";
        }
        if (ehInternacional(e)) {
            String origem = rotuloDeOrigem(e.getOriginalLanguage());
            return origem != null ? origem : "Cinema mundial";
        }
        if (e.isTrendingTmdb() || e.isTrendingTrakt()) {
            return "Em alta esta semana";
        }
        if (e.getNitrateRecentCount() >= 2) {
            return "Em alta no Nitrate";
        }
        if (e.getRtCritics() != null && e.getRtCritics() >= 78) {
            return "Aclamado pela crítica";
        }
        return "Bem avaliado";
    }

    /** micro-selo único e legível para o canto superior esquerdo do pôster */
    public static String gerarSelo(DiscoveryPoolEntry e, LocalDate hoje) {
        if (e.getRtCritics() != null && e.getRtCritics() >= 75) {
            return e.getRtCritics() + "% crítica";
        }
        if (e.isInTheatersBr() && diasDesdeLancamento(e, hoje) <= 90) {
            return "Nos cinemas";
        }
        if (e.isTrendingTmdb() && e.isTrendingTrakt()) {
            return "Em alta";
        }
        if (ehJoia(e, hoje)) {
            return "Joia";
        }
        if (e.getTmdbRating() != null && e.getTmdbRating() >= 7.0) {
            return String.format(Locale.US, "★ %.1f", e.getTmdbRating());
        }
        return "Em alta";
    }

    public record Selecao(DiscoveryPoolEntry destaque, List<DiscoveryPoolEntry> itens, int totalElegiveis) {}

    /**
     * Filtra o pool para o usuário, aplica rotação determinística + composição por cotas + travas de
     * diversidade e retorna 1 destaque editorial + até 6 itens de grade.
     */
    public static Selecao selecionar(
            List<DiscoveryPoolEntry> pool,
            String tab,
            Set<Long> tmdbExcluidos,
            Set<String> generosRejeitados,
            Map<Long, String> franquiaPorTmdbId,
            LocalDate hoje,
            Long userId,
            int seed
    ) {
        String aba = normalizarTab(tab);
        List<DiscoveryPoolEntry> elegiveis = new ArrayList<>();
        for (DiscoveryPoolEntry entry : pool) {
            if (tmdbExcluidos.contains(entry.getTmdbId())) continue;
            if (!elegivel(entry, hoje)) continue;
            if (!correspondeATab(entry, aba, hoje)) continue;
            elegiveis.add(entry);
        }
        if (elegiveis.isEmpty()) {
            return new Selecao(null, List.of(), 0);
        }

        long chaveDia = hoje.toEpochDay();
        long chaveUsuario = userId == null ? 0L : userId;
        int rotacao = Math.max(0, seed);

        // Pontuação ajustada para este usuário + leve variação determinística pela janela do dia e pelo botão "Renovar"
        Map<Long, Double> pontos = new HashMap<>(elegiveis.size());
        for (DiscoveryPoolEntry entry : elegiveis) {
            double p = entry.getDiscoveryScore();
            if (!generosRejeitados.isEmpty()) {
                List<String> gs = entry.genreList();
                if (!gs.isEmpty() && gs.stream().allMatch(generosRejeitados::contains)) {
                    p *= 0.72;
                } else if (gs.stream().anyMatch(generosRejeitados::contains)) {
                    p *= 0.88;
                }
            }
            // seed=0: jitter sutil (±7%) que muda a cada dia; seed>0 ("Renovar"): rotação ampla dentro do pool bom
            double ruido = hashUnitario(entry.getTmdbId(), chaveDia, chaveUsuario, rotacao);
            double amplitude = rotacao == 0 ? 0.14 : 0.42;
            p *= (1.0 - amplitude / 2.0 + ruido * amplitude);
            pontos.put(entry.getTmdbId(), p);
        }

        elegiveis.sort(Comparator.comparingDouble((DiscoveryPoolEntry e) -> pontos.getOrDefault(e.getTmdbId(), 0.0)).reversed()
                .thenComparing(DiscoveryPoolEntry::getTmdbId));

        // Em "Renovar" (seed > 0), faz também um deslocamento suave na janela para evitar devolver o mesmo topo
        List<DiscoveryPoolEntry> ordenados = rotacionarJanela(elegiveis, rotacao, TAMANHO_VITRINE);

        List<DiscoveryPoolEntry> escolhidos = TAB_ALL.equals(aba)
                ? comporCuradoriaMista(ordenados, franquiaPorTmdbId, hoje)
                : comporComDiversidade(ordenados, franquiaPorTmdbId, TAMANHO_VITRINE, false);

        if (escolhidos.isEmpty()) {
            return new Selecao(null, List.of(), elegiveis.size());
        }

        // Promove a destaque o melhor candidato que tenha backdrop + sinopse (para o card cinematográfico brilhar)
        int idxDestaque = 0;
        for (int i = 0; i < escolhidos.size(); i++) {
            DiscoveryPoolEntry c = escolhidos.get(i);
            if (temBackdropESinopse(c)) {
                idxDestaque = i;
                break;
            }
        }
        DiscoveryPoolEntry destaque = escolhidos.get(idxDestaque);
        List<DiscoveryPoolEntry> grade = new ArrayList<>(escolhidos.size() - 1);
        for (int i = 0; i < escolhidos.size(); i++) {
            if (i != idxDestaque) grade.add(escolhidos.get(i));
        }
        return new Selecao(destaque, grade, elegiveis.size());
    }

    /**
     * Composição editorial da aba principal ("Curadoria"):
     * mistura lançamentos em alta, aclamados, cinema mundial e ao menos 1 joia de anos anteriores,
     * respeitando travas de gênero, diretor e franquia.
     */
    private static List<DiscoveryPoolEntry> comporCuradoriaMista(
            List<DiscoveryPoolEntry> ordenados,
            Map<Long, String> franquiaPorTmdbId,
            LocalDate hoje
    ) {
        EstadoDiversidade estado = new EstadoDiversidade(true);
        List<DiscoveryPoolEntry> selecionados = new ArrayList<>(TAMANHO_VITRINE);
        Set<Long> usados = new HashSet<>();

        // Cotas alvo para 10 filmes: 3 Em alta, 2 Cinema mundial, 2 Joias escondidas, 3 Aclamados
        pegarCota(ordenados, e -> ehEmAlta(e, hoje), 3, estado, franquiaPorTmdbId, usados, selecionados);
        pegarCota(ordenados, DiscoveryCurator::ehInternacional, 2, estado, franquiaPorTmdbId, usados, selecionados);
        pegarCota(ordenados, e -> ehJoia(e, hoje), 2, estado, franquiaPorTmdbId, usados, selecionados);
        pegarCota(ordenados, DiscoveryCurator::ehAclamado, 3, estado, franquiaPorTmdbId, usados, selecionados);

        // Completa eventuais vagas restantes com o melhor disponível respeitando diversidade
        if (selecionados.size() < TAMANHO_VITRINE) {
            pegarCota(ordenados, e -> true, TAMANHO_VITRINE - selecionados.size(), estado, franquiaPorTmdbId, usados, selecionados);
        }
        // Fallback final: se alguma trava ficou rígida demais para um pool pequeno, completa sem trava de gênero
        if (selecionados.size() < TAMANHO_VITRINE) {
            for (DiscoveryPoolEntry e : ordenados) {
                if (selecionados.size() >= TAMANHO_VITRINE) break;
                if (usados.add(e.getTmdbId())) selecionados.add(e);
            }
        }
        return selecionados;
    }

    private static List<DiscoveryPoolEntry> comporComDiversidade(
            List<DiscoveryPoolEntry> ordenados,
            Map<Long, String> franquiaPorTmdbId,
            int limite,
            boolean limitarFranquiaTotal
    ) {
        EstadoDiversidade estado = new EstadoDiversidade(limitarFranquiaTotal);
        List<DiscoveryPoolEntry> selecionados = new ArrayList<>(limite);
        Set<Long> usados = new HashSet<>();
        pegarCota(ordenados, e -> true, limite, estado, franquiaPorTmdbId, usados, selecionados);
        if (selecionados.size() < limite) {
            for (DiscoveryPoolEntry e : ordenados) {
                if (selecionados.size() >= limite) break;
                if (usados.add(e.getTmdbId())) selecionados.add(e);
            }
        }
        return selecionados;
    }

    private static void pegarCota(
            List<DiscoveryPoolEntry> ordenados,
            java.util.function.Predicate<DiscoveryPoolEntry> filtro,
            int quantos,
            EstadoDiversidade estado,
            Map<Long, String> franquiaPorTmdbId,
            Set<Long> usados,
            List<DiscoveryPoolEntry> destino
    ) {
        int adicionados = 0;
        for (DiscoveryPoolEntry e : ordenados) {
            if (adicionados >= quantos || destino.size() >= TAMANHO_VITRINE) break;
            if (usados.contains(e.getTmdbId()) || !filtro.test(e)) continue;
            String franquia = franquiaPorTmdbId.get(e.getTmdbId());
            if (!estado.aceita(e, franquia)) continue;
            usados.add(e.getTmdbId());
            estado.registrar(e, franquia);
            destino.add(e);
            adicionados++;
        }
    }

    private static final class EstadoDiversidade {
        private final boolean limitarFranquiaTotal;
        private final Map<String, Integer> generosPrincipais = new HashMap<>();
        private final Map<String, Integer> diretores = new HashMap<>();
        private final Set<String> franquias = new HashSet<>();
        private int totalFranquias = 0;

        private EstadoDiversidade(boolean limitarFranquiaTotal) {
            this.limitarFranquiaTotal = limitarFranquiaTotal;
        }

        boolean aceita(DiscoveryPoolEntry e, String franquia) {
            List<String> gs = e.genreList();
            if (!gs.isEmpty() && generosPrincipais.getOrDefault(gs.get(0), 0) >= MAX_MESMO_GENERO) {
                return false;
            }
            if (e.getDirector() != null && !e.getDirector().isBlank()) {
                String dir = e.getDirector().toLowerCase(Locale.ROOT);
                if (diretores.getOrDefault(dir, 0) >= MAX_MESMO_DIRETOR) return false;
            }
            if (franquia != null && !franquia.isBlank()) {
                String f = franquia.toLowerCase(Locale.ROOT);
                if (franquias.contains(f)) return false;
                if (limitarFranquiaTotal && totalFranquias >= MAX_FRANQUIA_NA_CURADORIA) return false;
            }
            return true;
        }

        void registrar(DiscoveryPoolEntry e, String franquia) {
            List<String> gs = e.genreList();
            if (!gs.isEmpty()) generosPrincipais.merge(gs.get(0), 1, Integer::sum);
            if (e.getDirector() != null && !e.getDirector().isBlank()) {
                diretores.merge(e.getDirector().toLowerCase(Locale.ROOT), 1, Integer::sum);
            }
            if (franquia != null && !franquia.isBlank()) {
                franquias.add(franquia.toLowerCase(Locale.ROOT));
                totalFranquias++;
            }
        }
    }

    private static List<DiscoveryPoolEntry> rotacionarJanela(List<DiscoveryPoolEntry> lista, int rotacao, int tamanho) {
        if (rotacao <= 0 || lista.size() <= tamanho) return lista;
        int passo = Math.min(tamanho, Math.max(3, lista.size() / 3));
        int inicio = (rotacao * passo) % lista.size();
        List<DiscoveryPoolEntry> resultado = new ArrayList<>(lista.size());
        resultado.addAll(lista.subList(inicio, lista.size()));
        resultado.addAll(lista.subList(0, inicio));
        return resultado;
    }

    private static boolean temBackdropESinopse(DiscoveryPoolEntry e) {
        return e.getBackdropPath() != null && !e.getBackdropPath().isBlank()
                && e.getOverview() != null && !e.getOverview().isBlank();
    }

    private static long diasDesdeLancamento(DiscoveryPoolEntry e, LocalDate hoje) {
        if (e.getReleaseDate() != null) {
            return Math.max(0, ChronoUnit.DAYS.between(e.getReleaseDate(), hoje));
        }
        if (e.getReleaseYear() != null) {
            return Math.max(0, ChronoUnit.DAYS.between(LocalDate.of(e.getReleaseYear(), 7, 1), hoje));
        }
        return 3650;
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    /** hash determinístico em [0, 1) usando splitmix64 */
    private static double hashUnitario(long a, long b, long c, long d) {
        long z = a * 0x9E3779B97F4A7C15L ^ (b * 0xBF58476D1CE4E5B9L) ^ (c * 0x94D049BB133111EBL) ^ (d * 0xD6E8FEB86659FD93L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z = z ^ (z >>> 31);
        return ((z >>> 11) * 0x1.0p-53);
    }
}
