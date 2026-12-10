package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.Genre;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.graph.MovieGraph;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Diversificação iterativa baseada em Maximal Marginal Relevance (MMR):
 *
 *   MMR(c) = lambda * relevanciaNormalizada(c) - (1 - lambda) * redundancia(c, selecionados)
 *            - penalidadeGradualDeConcentracao(c, selecionados)
 *
 * Em vez de cortar rigidamente candidatos ou ordenar apenas pela nota individual, combina
 * afinidade com diversidade estrutural do grafo e penalidades graduais (configuráveis) para
 * excesso de mesmo ator principal, mesmo diretor, mesma franquia, concentração de gênero e
 * repetição de dupla diretor+ator.
 */
public class MmrDiversifier {

    public record Config(
            double lambda,
            int limiteAtorPrincipal,
            int limiteDiretor,
            int limiteFranquia,
            int limiteGenero,
            double amortecimentoExcessoAtor,
            double amortecimentoExcessoDiretor,
            double amortecimentoExcessoFranquia,
            double amortecimentoExcessoGenero,
            double amortecimentoDuplaDiretorAtor,
            double pesoMaxRedundancia
    ) {
        public static final Config PADRAO = new Config(
                0.72,  // equilíbrio relevância vs. diversidade
                2,     // máximo suave de filmes com o mesmo ator principal
                2,     // máximo suave por diretor
                2,     // máximo suave por franquia
                5,     // limite suave de concentração por gênero na lista de 12
                0.45,  // amortecimento multiplicativo gradual por filme além do limite de ator principal
                0.45,  // amortecimento multiplicativo gradual por filme além do limite de diretor
                0.45,  // amortecimento multiplicativo gradual por filme além do limite de franquia
                0.92,  // amortecimento suave por concentração excessiva de gênero
                0.70,  // amortecimento quando a mesma dupla diretor+ator já apareceu
                0.65   // 65% máxima redundância + 35% média de redundância com os selecionados
        );
    }

    private final Config config;

    public MmrDiversifier() {
        this(Config.PADRAO);
    }

    public MmrDiversifier(Config config) {
        this.config = config;
    }

    public Config getConfig() {
        return config;
    }

    /**
     * Seleciona até {@code limite} recomendações a partir de {@code candidatos} (espera-se em ordem
     * decrescente de pontuação), ignorando {@code jaRegistrados} e duplicados.
     */
    public List<RecommendationResult> selecionar(List<RecommendationResult> candidatos,
                                                 Set<Long> jaRegistrados,
                                                 MovieGraph grafo,
                                                 int limite,
                                                 Long ignorarUsuario) {
        if (limite <= 0 || candidatos.isEmpty()) return List.of();

        // Filtra já registrados e duplicados preservando a ordem original, limitando o pool
        // para manter complexidade constante mesmo em usuários com diários enormes
        int maxPool = Math.max(limite * 8, 96);
        List<RecommendationResult> pool = new ArrayList<>(Math.min(candidatos.size(), maxPool));
        Set<Long> vistos = new HashSet<>();
        double maxScore = 0.0;
        for (RecommendationResult r : candidatos) {
            Long id = r.getMovie().getId();
            if (jaRegistrados.contains(id) || !vistos.add(id)) continue;
            pool.add(r);
            if (r.getScore() > maxScore) maxScore = r.getScore();
            if (pool.size() >= maxPool) break;
        }
        if (pool.isEmpty()) return List.of();
        if (pool.size() <= 1 || limite == 1) return List.of(pool.get(0));

        // Normalização logarítmica suave: evita que um único outlier comprima candidatos
        // legítimos (#2..#15) perto de zero e deixe filmes genéricos passarem na frente
        double logMax = maxScore > 0 ? Math.log1p(maxScore) : 1.0;
        int n = pool.size();
        double[] relevancia = new double[n];
        for (int i = 0; i < n; i++) {
            relevancia[i] = Math.max(0.0, Math.log1p(Math.max(0.0, pool.get(i).getScore())) / logMax);
        }

        // Estado incremental de concentração e similaridade acumulada contra os selecionados
        boolean[] usado = new boolean[n];
        double[] maxSim = new double[n];
        double[] somaSim = new double[n];
        Map<String, Integer> contagemDiretor = new HashMap<>();
        Map<String, Integer> contagemFranquia = new HashMap<>();
        Map<String, Integer> contagemAtorPrincipal = new HashMap<>();
        Map<String, Integer> contagemGenero = new HashMap<>();
        Set<String> duplasDiretorAtor = new HashSet<>();

        int alvo = Math.min(limite, n);
        List<RecommendationResult> selecionados = new ArrayList<>(alvo);

        // 1º item: o mais relevante
        int melhorInicial = 0;
        for (int i = 1; i < n; i++) {
            if (relevancia[i] > relevancia[melhorInicial]) {
                melhorInicial = i;
            }
        }
        escolher(melhorInicial, pool, usado, selecionados, grafo, ignorarUsuario,
                maxSim, somaSim, contagemDiretor, contagemFranquia, contagemAtorPrincipal, contagemGenero, duplasDiretorAtor);

        // Itens seguintes: maximiza MMR(c) iterativamente
        while (selecionados.size() < alvo) {
            int qtdSel = selecionados.size();
            int melhorIdx = -1;
            double melhorMmr = Double.NEGATIVE_INFINITY;

            for (int i = 0; i < n; i++) {
                if (usado[i]) continue;

                double mediaSim = somaSim[i] / qtdSel;
                double redundancia = config.pesoMaxRedundancia() * maxSim[i]
                        + (1.0 - config.pesoMaxRedundancia()) * mediaSim;

                double fatorConcentracao = fatorConcentracao(pool.get(i).getMovie(),
                        contagemDiretor, contagemFranquia, contagemAtorPrincipal, contagemGenero, duplasDiretorAtor);

                // MMR(c) = lambda * relevancia(c) - (1 - lambda) * redundancia(c, S), modulado
                // proporcionalmente pelo amortecimento gradual de concentração
                double mmrBase = config.lambda() * relevancia[i]
                        - (1.0 - config.lambda()) * redundancia * (0.4 + 0.6 * relevancia[i]);
                double mmr = mmrBase > 0 ? mmrBase * fatorConcentracao : mmrBase / Math.max(0.1, fatorConcentracao);

                if (melhorIdx == -1 || mmr > melhorMmr + 1e-9
                        || (Math.abs(mmr - melhorMmr) <= 1e-9 && pool.get(i).getScore() > pool.get(melhorIdx).getScore())) {
                    melhorMmr = mmr;
                    melhorIdx = i;
                }
            }
            if (melhorIdx == -1) break;

            escolher(melhorIdx, pool, usado, selecionados, grafo, ignorarUsuario,
                    maxSim, somaSim, contagemDiretor, contagemFranquia, contagemAtorPrincipal, contagemGenero, duplasDiretorAtor);
        }

        return selecionados;
    }

    private void escolher(int idx,
                          List<RecommendationResult> pool,
                          boolean[] usado,
                          List<RecommendationResult> selecionados,
                          MovieGraph grafo,
                          Long ignorarUsuario,
                          double[] maxSim,
                          double[] somaSim,
                          Map<String, Integer> contagemDiretor,
                          Map<String, Integer> contagemFranquia,
                          Map<String, Integer> contagemAtorPrincipal,
                          Map<String, Integer> contagemGenero,
                          Set<String> duplasDiretorAtor) {
        usado[idx] = true;
        RecommendationResult escolhido = pool.get(idx);
        Movie filme = escolhido.getMovie();
        selecionados.add(escolhido);

        // Atualiza contadores de concentração
        String diretor = chaveDiretor(filme);
        if (diretor != null) {
            contagemDiretor.merge(diretor, 1, Integer::sum);
        }
        String franquia = chaveFranquia(filme);
        if (franquia != null) {
            contagemFranquia.merge(franquia, 1, Integer::sum);
        }
        for (String ator : atoresPrincipais(filme)) {
            contagemAtorPrincipal.merge(ator, 1, Integer::sum);
            if (diretor != null) {
                duplasDiretorAtor.add(diretor + "|" + ator);
            }
        }
        for (String genero : generos(filme)) {
            contagemGenero.merge(genero, 1, Integer::sum);
        }

        // Atualiza similaridades incrementais para os candidatos restantes
        for (int i = 0; i < pool.size(); i++) {
            if (usado[i]) continue;
            double sim = grafo.similaridadeEntre(pool.get(i).getMovie(), filme, ignorarUsuario);
            if (sim > maxSim[i]) maxSim[i] = sim;
            somaSim[i] += sim;
        }
    }

    /**
     * Amortecimento gradual em (0, 1]: nunca descarta rigidamente um candidato extraordinário,
     * mas reduz progressivamente sua prioridade conforme a repetição cresce.
     */
    private double fatorConcentracao(Movie filme,
                                     Map<String, Integer> contagemDiretor,
                                     Map<String, Integer> contagemFranquia,
                                     Map<String, Integer> contagemAtorPrincipal,
                                     Map<String, Integer> contagemGenero,
                                     Set<String> duplasDiretorAtor) {
        double fator = 1.0;

        String diretor = chaveDiretor(filme);
        if (diretor != null) {
            int qtd = contagemDiretor.getOrDefault(diretor, 0);
            if (qtd >= config.limiteDiretor()) {
                fator *= Math.pow(config.amortecimentoExcessoDiretor(), qtd - config.limiteDiretor() + 1);
            }
        }

        String franquia = chaveFranquia(filme);
        if (franquia != null) {
            int qtd = contagemFranquia.getOrDefault(franquia, 0);
            if (qtd >= config.limiteFranquia()) {
                fator *= Math.pow(config.amortecimentoExcessoFranquia(), qtd - config.limiteFranquia() + 1);
            }
        }

        double menorFatorAtor = 1.0;
        boolean repeteDupla = false;
        for (String ator : atoresPrincipais(filme)) {
            int qtd = contagemAtorPrincipal.getOrDefault(ator, 0);
            if (qtd >= config.limiteAtorPrincipal()) {
                double f = Math.pow(config.amortecimentoExcessoAtor(), qtd - config.limiteAtorPrincipal() + 1);
                if (f < menorFatorAtor) menorFatorAtor = f;
            }
            if (diretor != null && duplasDiretorAtor.contains(diretor + "|" + ator)) {
                repeteDupla = true;
            }
        }
        fator *= menorFatorAtor;
        if (repeteDupla) {
            fator *= config.amortecimentoDuplaDiretorAtor();
        }

        List<String> listaGeneros = generos(filme);
        if (!listaGeneros.isEmpty()) {
            double somaFatorGenero = 0.0;
            for (String g : listaGeneros) {
                int qtd = contagemGenero.getOrDefault(g, 0);
                if (qtd >= config.limiteGenero()) {
                    somaFatorGenero += Math.pow(config.amortecimentoExcessoGenero(), qtd - config.limiteGenero() + 1);
                } else {
                    somaFatorGenero += 1.0;
                }
            }
            fator *= somaFatorGenero / listaGeneros.size();
        }

        return fator;
    }

    private static String chaveDiretor(Movie filme) {
        if (filme.getDirector() == null) return null;
        return filme.getDirector().getId() != null
                ? "#" + filme.getDirector().getId()
                : filme.getDirector().getName().toLowerCase();
    }

    private static String chaveFranquia(Movie filme) {
        if (filme.getFranchise() == null) return null;
        return filme.getFranchise().getId() != null
                ? "#" + filme.getFranchise().getId()
                : filme.getFranchise().getName().toLowerCase();
    }

    private static Set<String> atoresPrincipais(Movie filme) {
        Set<String> chaves = new HashSet<>();
        for (MovieCast mc : filme.getCast()) {
            if (mc.getRole() == RoleType.PROTAGONIST) {
                chaves.add(mc.getActor().getId() != null
                        ? "#" + mc.getActor().getId()
                        : mc.getActor().getName().toLowerCase());
            }
        }
        return chaves;
    }

    private static List<String> generos(Movie filme) {
        List<String> chaves = new ArrayList<>(filme.getGenres().size());
        for (Genre g : filme.getGenres()) {
            chaves.add(g.getId() != null ? "#" + g.getId() : g.getName().toLowerCase());
        }
        return chaves;
    }
}
