package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.MovieCast;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.services.RecommendationService;
import com.lucasbarros.nitrate.services.RecommendationService.Ajustes;
import com.lucasbarros.nitrate.services.RecommendationService.Entrada;
import com.lucasbarros.nitrate.services.RecommendationService.Favorito;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;
import com.lucasbarros.nitrate.taste.TasteMatcher.Preferencias;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Avaliador offline sem dependência de banco de dados.
 *
 * Suporta dois modos de simulação temporal sem vazamento de dados futuros:
 * 1. Últimos N positivos escondidos (compatível com /admin/recommendations/evaluate).
 * 2. Divisão cronológica por fração (ex.: primeiros 80% do diário como treino, últimos 20% como teste).
 *
 * Calcula Precision@K, Recall@K, NDCG@K, HitRate@K, MRR, Intra-List Diversity (ILD),
 * Catalog Coverage, Novelty e métricas de concentração (máximo por ator principal e por diretor).
 */
public class RecommendationEvaluator {

    public static final int TOP_K_PADRAO = 12;
    private static final int CURTIDAS_MINIMAS_TREINO = 5;

    public record UsuarioHistorico(
            Long userId,
            List<Registro> registros,
            List<Long> sementesDoQuestionario,
            Preferencias gosto,
            List<Favorito> favoritos,
            List<Long> dispensados
    ) {}

    public sealed interface ModoCorte permits CorteUltimosPositivos, CorteTemporalProporcional {}

    /** Esconde os últimos {@code escondidos} filmes positivos distintos e recorta o diário antes do mais antigo deles. */
    public record CorteUltimosPositivos(int escondidos) implements ModoCorte {}

    /** Usa os primeiros {@code fracaoTreino} registros cronológicos (ex.: 0.80) e avalia nos positivos futuros. */
    public record CorteTemporalProporcional(double fracaoTreino, int minimoRegistros) implements ModoCorte {}

    public record Metricas(
            int pessoasAvaliadas,
            double mediaEscondidosPorPessoa,
            double acertoEmK,
            double precisionEmK,
            double recallEmK,
            double ndcgEmK,
            double mrr,
            double diversidadeIntraLista,
            double coberturaDoCatalogo,
            double novidade,
            double maxMesmoAtorPrincipal,
            double maxMesmoDiretor,
            double mediaDeRecomendacoes,
            long milissegundos
    ) {}

    public record Deltas(
            double acertoEmK,
            double precisionEmK,
            double recallEmK,
            double ndcgEmK,
            double mrr,
            double diversidadeIntraLista,
            double coberturaDoCatalogo,
            double novidade,
            double maxMesmoAtorPrincipal,
            double maxMesmoDiretor
    ) {}

    public record Comparacao(Metricas baseline, Metricas novaVersao, Deltas deltas) {}

    private final RecommendationService recommendationService;

    public RecommendationEvaluator(RecommendationService recommendationService) {
        this.recommendationService = recommendationService;
    }

    public Metricas avaliar(List<UsuarioHistorico> usuarios,
                            MovieGraph grafo,
                            Ajustes ajustes,
                            ModoCorte modoCorte,
                            int topK,
                            int maxPessoas) {
        long inicio = System.currentTimeMillis();
        // Na avaliação offline, sempre ignora as curtidas da própria pessoa no CO_LIKED para evitar vazamento
        Ajustes ajustesSemVazamento = new Ajustes(
                ajustes.engine(),
                ajustes.tiposDesligados(),
                true,
                ajustes.diversificacaoMmr(),
                ajustes.sementesHibridas()
        );

        int pessoas = 0;
        int comAcerto = 0;
        double somaEscondidos = 0.0;
        double somaPrecision = 0.0;
        double somaRecall = 0.0;
        double somaNdcg = 0.0;
        double somaMrr = 0.0;
        double somaIld = 0.0;
        double somaNovidade = 0.0;
        double somaMaxAtor = 0.0;
        double somaMaxDiretor = 0.0;
        long somaRecomendacoes = 0;
        Set<Long> recomendadosNoTotal = new HashSet<>();

        int totalUsuariosGrafo = Math.max(1, grafo.totalUsuariosComCurtidas());
        double maxInfoBits = Math.log(totalUsuariosGrafo + 2.0) / Math.log(2.0);

        for (UsuarioHistorico usuario : usuarios) {
            if (pessoas >= maxPessoas) break;

            Split split = recortar(usuario, grafo, modoCorte);
            if (split == null) continue;

            List<RecommendationResult> recomendados = recommendationService.calcular(split.entrada(), ajustesSemVazamento, grafo);
            int limite = Math.min(topK, recomendados.size());
            List<Movie> listaTop = new ArrayList<>(limite);

            int achados = 0;
            int primeiraPosicao = 0;
            double dcg = 0.0;

            for (int i = 0; i < limite; i++) {
                Movie filme = recomendados.get(i).getMovie();
                listaTop.add(filme);
                recomendadosNoTotal.add(filme.getId());
                if (split.relevantes().contains(filme.getId())) {
                    achados++;
                    if (primeiraPosicao == 0) primeiraPosicao = i + 1;
                    dcg += 1.0 / log2(i + 2);
                }
            }

            double idcg = calcularIdcg(Math.min(topK, split.relevantes().size()));

            pessoas++;
            somaEscondidos += split.relevantes().size();
            if (achados > 0) comAcerto++;
            somaPrecision += topK == 0 ? 0.0 : (double) achados / topK;
            somaRecall += (double) achados / split.relevantes().size();
            somaNdcg += idcg > 0 ? dcg / idcg : 0.0;
            somaMrr += primeiraPosicao == 0 ? 0.0 : 1.0 / primeiraPosicao;
            somaIld += calcularIld(listaTop, grafo, usuario.userId());
            somaNovidade += calcularNovidade(listaTop, grafo, totalUsuariosGrafo, maxInfoBits);
            somaMaxAtor += maxMesmoAtorPrincipal(listaTop);
            somaMaxDiretor += maxMesmoDiretor(listaTop);
            somaRecomendacoes += limite;
        }

        int catalogoElegivel = 0;
        for (Movie m : grafo.getAllMovies()) {
            if (m.jaEstreou()) catalogoElegivel++;
        }
        int catalogo = Math.max(1, catalogoElegivel);

        return new Metricas(
                pessoas,
                arredondar(pessoas == 0 ? 0 : somaEscondidos / pessoas),
                arredondar(pessoas == 0 ? 0 : (double) comAcerto / pessoas),
                arredondar(pessoas == 0 ? 0 : somaPrecision / pessoas),
                arredondar(pessoas == 0 ? 0 : somaRecall / pessoas),
                arredondar(pessoas == 0 ? 0 : somaNdcg / pessoas),
                arredondar(pessoas == 0 ? 0 : somaMrr / pessoas),
                arredondar(pessoas == 0 ? 0 : somaIld / pessoas),
                arredondar((double) recomendadosNoTotal.size() / catalogo),
                arredondar(pessoas == 0 ? 0 : somaNovidade / pessoas),
                arredondar(pessoas == 0 ? 0 : somaMaxAtor / pessoas),
                arredondar(pessoas == 0 ? 0 : somaMaxDiretor / pessoas),
                arredondar(pessoas == 0 ? 0 : (double) somaRecomendacoes / pessoas),
                System.currentTimeMillis() - inicio
        );
    }

    public Comparacao comparar(List<UsuarioHistorico> usuarios,
                               MovieGraph grafo,
                               Ajustes baseline,
                               Ajustes novaVersao,
                               ModoCorte modoCorte,
                               int topK,
                               int maxPessoas) {
        Metricas base = avaliar(usuarios, grafo, baseline, modoCorte, topK, maxPessoas);
        Metricas nova = avaliar(usuarios, grafo, novaVersao, modoCorte, topK, maxPessoas);
        Deltas deltas = new Deltas(
                arredondar(nova.acertoEmK() - base.acertoEmK()),
                arredondar(nova.precisionEmK() - base.precisionEmK()),
                arredondar(nova.recallEmK() - base.recallEmK()),
                arredondar(nova.ndcgEmK() - base.ndcgEmK()),
                arredondar(nova.mrr() - base.mrr()),
                arredondar(nova.diversidadeIntraLista() - base.diversidadeIntraLista()),
                arredondar(nova.coberturaDoCatalogo() - base.coberturaDoCatalogo()),
                arredondar(nova.novidade() - base.novidade()),
                arredondar(nova.maxMesmoAtorPrincipal() - base.maxMesmoAtorPrincipal()),
                arredondar(nova.maxMesmoDiretor() - base.maxMesmoDiretor())
        );
        return new Comparacao(base, nova, deltas);
    }

    /** Intra-List Diversity (ILD): média de (1 - similaridade(a, b)) sobre todos os pares da lista. */
    public static double calcularIld(List<Movie> lista, MovieGraph grafo, Long ignorarUsuario) {
        int n = lista.size();
        if (n < 2) return 0.0;
        double somaDissimilaridade = 0.0;
        int pares = 0;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                somaDissimilaridade += 1.0 - grafo.similaridadeEntre(lista.get(i), lista.get(j), ignorarUsuario);
                pares++;
            }
        }
        return pares == 0 ? 0.0 : somaDissimilaridade / pares;
    }

    /** Máximo de filmes na lista com o mesmo ator principal (RoleType.PROTAGONIST). */
    public static int maxMesmoAtorPrincipal(List<Movie> lista) {
        Map<String, Integer> contagem = new HashMap<>();
        int max = 0;
        for (Movie m : lista) {
            Set<String> noFilme = new HashSet<>();
            for (MovieCast mc : m.getCast()) {
                if (mc.getRole() == RoleType.PROTAGONIST && mc.getActor() != null) {
                    String k = mc.getActor().getId() != null
                            ? "#" + mc.getActor().getId()
                            : mc.getActor().getName().toLowerCase();
                    if (noFilme.add(k)) {
                        int c = contagem.merge(k, 1, Integer::sum);
                        if (c > max) max = c;
                    }
                }
            }
        }
        return max;
    }

    /** Máximo de filmes na lista dirigidos pela mesma pessoa. */
    public static int maxMesmoDiretor(List<Movie> lista) {
        Map<String, Integer> contagem = new HashMap<>();
        int max = 0;
        for (Movie m : lista) {
            if (m.getDirector() == null) continue;
            String k = m.getDirector().getId() != null
                    ? "#" + m.getDirector().getId()
                    : m.getDirector().getName().toLowerCase();
            int c = contagem.merge(k, 1, Integer::sum);
            if (c > max) max = c;
        }
        return max;
    }

    private record Split(Entrada entrada, Set<Long> relevantes) {}

    private Split recortar(UsuarioHistorico usuario, MovieGraph grafo, ModoCorte modoCorte) {
        if (modoCorte instanceof CorteUltimosPositivos(int escondidos)) {
            List<Registro> registros = new ArrayList<>(usuario.registros());
            registros.sort(Comparator.comparing(Registro::data).reversed()
                    .thenComparing(Registro::createdAt, Comparator.reverseOrder()));

            LinkedHashSet<Long> curtidos = new LinkedHashSet<>();
            for (Registro r : registros) {
                Movie filme = grafo.getMovie(r.movieId());
                if (r.positivo() && filme != null && filme.jaEstreou()) curtidos.add(r.movieId());
            }
            if (curtidos.size() < escondidos + CURTIDAS_MINIMAS_TREINO) return null;

            Set<Long> escondidosDaPessoa = new HashSet<>(curtidos.stream().limit(escondidos).toList());
            LocalDate corte = registros.stream()
                    .filter(r -> escondidosDaPessoa.contains(r.movieId()))
                    .map(Registro::data).min(Comparator.naturalOrder()).orElseThrow();

            List<Registro> antes = registros.stream()
                    .filter(r -> !escondidosDaPessoa.contains(r.movieId()) && !r.data().isAfter(corte))
                    .toList();

            List<Long> sementesQuiz = usuario.sementesDoQuestionario().stream()
                    .filter(id -> !escondidosDaPessoa.contains(id))
                    .toList();
            List<Long> dispensados = usuario.dispensados().stream()
                    .filter(id -> !escondidosDaPessoa.contains(id))
                    .toList();

            Entrada entrada = new Entrada(usuario.userId(), antes, sementesQuiz, usuario.gosto(),
                    usuario.favoritos(), dispensados);
            return new Split(entrada, escondidosDaPessoa);
        }

        if (modoCorte instanceof CorteTemporalProporcional(double fracaoTreino, int minimoRegistros)) {
            List<Registro> cronologico = new ArrayList<>(usuario.registros());
            cronologico.sort(Comparator.comparing(Registro::data)
                    .thenComparing(Registro::createdAt));
            if (cronologico.size() < minimoRegistros) return null;

            int pontoCorte = Math.max(1, Math.min(cronologico.size() - 1, (int) Math.floor(cronologico.size() * fracaoTreino)));
            List<Registro> treino = new ArrayList<>(cronologico.subList(0, pontoCorte));
            List<Registro> futuro = cronologico.subList(pontoCorte, cronologico.size());

            Set<Long> vistosNoTreino = new HashSet<>();
            long positivosNoTreino = 0;
            for (Registro r : treino) {
                vistosNoTreino.add(r.movieId());
                if (r.positivo() && grafo.getMovie(r.movieId()) != null) positivosNoTreino++;
            }
            if (positivosNoTreino < CURTIDAS_MINIMAS_TREINO) return null;

            // Apenas filmes positivos inéditos no futuro (que não foram vistos no treino e estão no grafo)
            Set<Long> relevantes = new HashSet<>();
            for (Registro r : futuro) {
                Movie filme = grafo.getMovie(r.movieId());
                if (r.positivo() && filme != null && filme.jaEstreou() && !vistosNoTreino.contains(r.movieId())) {
                    relevantes.add(r.movieId());
                }
            }
            if (relevantes.isEmpty()) return null;

            List<Long> sementesQuiz = usuario.sementesDoQuestionario().stream()
                    .filter(id -> !relevantes.contains(id))
                    .toList();
            List<Long> dispensados = usuario.dispensados().stream()
                    .filter(id -> !relevantes.contains(id))
                    .toList();

            Entrada entrada = new Entrada(usuario.userId(), treino, sementesQuiz, usuario.gosto(),
                    usuario.favoritos(), dispensados);
            return new Split(entrada, relevantes);
        }

        return null;
    }

    private static double calcularNovidade(List<Movie> lista, MovieGraph grafo, int totalUsuarios, double maxInfoBits) {
        if (lista.isEmpty() || maxInfoBits <= 0) return 0.0;
        double soma = 0.0;
        for (Movie m : lista) {
            int curtidas = grafo.totalCurtidas(m.getId());
            double prob = (curtidas + 1.0) / (totalUsuarios + 2.0);
            double selfInfo = -log2(prob);
            soma += Math.min(1.0, selfInfo / maxInfoBits);
        }
        return soma / lista.size();
    }

    private static double calcularIdcg(int relevantesNoTopK) {
        double idcg = 0.0;
        for (int i = 0; i < relevantesNoTopK; i++) {
            idcg += 1.0 / log2(i + 2);
        }
        return idcg;
    }

    private static double log2(double x) {
        return Math.log(x) / Math.log(2.0);
    }

    private static double arredondar(double valor) {
        return Math.round(valor * 10000.0) / 10000.0;
    }
}
