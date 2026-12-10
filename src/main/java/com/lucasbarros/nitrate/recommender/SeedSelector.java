package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.services.RecommendationService;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Seleciona as sementes positivas do diário com estratégia híbrida:
 * - Preferências recentes (padrão: 3): os filmes positivos mais recentes, refletindo o momento atual.
 * - Preferências históricas (padrão: 2): selecionadas do restante do diário equilibrando nota,
 *   curtida, recência suavizada e diversidade (diretor, elenco, gênero, franquia e década) em
 *   relação às sementes já escolhidas.
 *
 * O peso final passado ao motor continua respeitando a recência (filmes antigos têm menos peso
 * que filmes recentes, sem desaparecerem do perfil).
 */
public class SeedSelector {

    public record Config(
            int maxSementes,
            int sementesRecentes,
            double diasRecenciaHistorica,
            double pesoQualidadeHistorica,
            double pesoDiversidadeHistorica
    ) {
        public static final Config PADRAO = new Config(
                5,     // total de sementes positivas
                3,     // vagas reservadas às preferências recentes
                365.0, // decaimento mais suave para eleger representantes históricos
                0.45,  // peso da afinidade/qualidade na escolha histórica
                0.55   // peso da diversidade em relação às sementes já escolhidas
        );
    }

    public record Resultado(Map<Long, Double> sementes, int curtidasReais) {}

    private final Config config;

    public SeedSelector() {
        this(Config.PADRAO);
    }

    public SeedSelector(Config config) {
        this.config = config;
    }

    /**
     * @param registrosOrdenados diário já ordenado do mais recente para o mais antigo
     */
    public Resultado selecionar(List<Registro> registrosOrdenados, MovieGraph grafo, LocalDate hoje) {
        // Deduplica filmes positivos mantendo o registro mais recente de cada obra (e ignorando
        // filmes cuja avaliação mais recente virou rejeição explícita)
        Set<Long> rejeitadoMaisRecente = new HashSet<>();
        Map<Long, Registro> positivosPorFilme = new LinkedHashMap<>();
        for (Registro r : registrosOrdenados) {
            Long id = r.movieId();
            if (positivosPorFilme.containsKey(id) || rejeitadoMaisRecente.contains(id)) continue;
            if (r.positivo()) {
                positivosPorFilme.put(id, r);
            } else if (r.rating() != null && r.rating() <= 2.0) {
                rejeitadoMaisRecente.add(id);
            }
        }

        int totalPositivos = positivosPorFilme.size();
        if (totalPositivos == 0) {
            return new Resultado(new LinkedHashMap<>(), 0);
        }

        // Separa candidatos presentes no grafo (para não desperdiçar vaga de semente)
        List<Registro> candidatosNoGrafo = new ArrayList<>();
        for (Registro r : positivosPorFilme.values()) {
            if (grafo.getMovie(r.movieId()) != null) {
                candidatosNoGrafo.add(r);
            }
        }

        Map<Long, Double> sementes = new LinkedHashMap<>();
        List<Movie> filmesEscolhidos = new ArrayList<>(config.maxSementes());

        // 1. Preferências recentes
        int limiteRecentes = Math.min(config.sementesRecentes(), candidatosNoGrafo.size());
        for (int i = 0; i < limiteRecentes && sementes.size() < config.maxSementes(); i++) {
            Registro r = candidatosNoGrafo.get(i);
            sementes.put(r.movieId(), RecommendationService.pesoDaSemente(r, hoje));
            filmesEscolhidos.add(grafo.getMovie(r.movieId()));
        }

        // 2. Preferências históricas diversificadas entre o restante do diário
        int vagasHistoricas = config.maxSementes() - sementes.size();
        if (vagasHistoricas > 0 && candidatosNoGrafo.size() > limiteRecentes) {
            List<Registro> restantes = new ArrayList<>(candidatosNoGrafo.subList(limiteRecentes, candidatosNoGrafo.size()));
            boolean[] usado = new boolean[restantes.size()];

            for (int vaga = 0; vaga < vagasHistoricas; vaga++) {
                int melhorIdx = -1;
                double melhorScore = Double.NEGATIVE_INFINITY;

                for (int i = 0; i < restantes.size(); i++) {
                    if (usado[i]) continue;
                    Registro r = restantes.get(i);
                    Movie filme = grafo.getMovie(r.movieId());
                    double score = pontuarHistorica(r, filme, filmesEscolhidos, grafo, hoje);
                    if (melhorIdx == -1 || score > melhorScore) {
                        melhorScore = score;
                        melhorIdx = i;
                    }
                }
                if (melhorIdx == -1) break;

                usado[melhorIdx] = true;
                Registro escolhida = restantes.get(melhorIdx);
                sementes.put(escolhida.movieId(), RecommendationService.pesoDaSemente(escolhida, hoje));
                filmesEscolhidos.add(grafo.getMovie(escolhida.movieId()));
            }
        }

        // curtidasReais mantém o mesmo teto (<= maxSementes) esperado pela lógica do questionário
        return new Resultado(sementes, Math.min(config.maxSementes(), totalPositivos));
    }

    private double pontuarHistorica(Registro registro,
                                    Movie candidato,
                                    List<Movie> jaEscolhidas,
                                    MovieGraph grafo,
                                    LocalDate hoje) {
        double nota = registro.rating() != null ? 0.4 + 0.15 * registro.rating() : 1.0;
        if (registro.liked() && registro.rating() != null) nota += 0.1;
        long dias = Math.max(0, ChronoUnit.DAYS.between(registro.data(), hoje));
        double recenciaSuave = 0.6 + 0.4 * Math.exp(-dias / config.diasRecenciaHistorica());
        double afinidadeBase = nota * recenciaSuave;

        double maxSim = 0.0;
        for (Movie escolhida : jaEscolhidas) {
            double sim = grafo.similaridadeEntre(candidato, escolhida);
            // Mesmo recorte de década aproxima um pouco mais características cinematográficas
            if (mesmaDecada(candidato, escolhida)) {
                sim = Math.min(1.0, sim + 0.08);
            }
            if (sim > maxSim) maxSim = sim;
        }
        double novidade = Math.max(0.0, 1.0 - maxSim);
        return afinidadeBase * (config.pesoQualidadeHistorica() + config.pesoDiversidadeHistorica() * novidade);
    }

    private static boolean mesmaDecada(Movie a, Movie b) {
        if (a.getReleaseYear() == null || b.getReleaseYear() == null) return false;
        return (a.getReleaseYear() / 10) == (b.getReleaseYear() / 10);
    }
}
