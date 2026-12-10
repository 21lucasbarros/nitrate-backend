package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.*;
import com.lucasbarros.nitrate.graph.MovieGraph;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.Comparacao;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.CorteTemporalProporcional;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.Metricas;
import com.lucasbarros.nitrate.recommender.RecommendationEvaluator.UsuarioHistorico;
import com.lucasbarros.nitrate.services.RecommendationService;
import com.lucasbarros.nitrate.services.RecommendationService.Ajustes;
import com.lucasbarros.nitrate.services.RecommendationService.Entrada;
import com.lucasbarros.nitrate.services.RecommendationService.Favorito;
import com.lucasbarros.nitrate.services.RecommendationService.Registro;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Avaliação offline e comparação direta Baseline (v1) vs. Fase 1 (MMR + Sementes Híbridas + Controle de Favoritos):
 * 1. Cenário real reproduzindo a bolha do perfil 21lucasbarros (Scorsese/De Niro).
 * 2. Simulação temporal 80/20 sem vazamento de futuro em perfis sintéticos realistas.
 * 3. Benchmark de desempenho completo do RecommendationService em catálogo de 20 mil filmes.
 */
class RecommendationEvolutionComparisonTest {

    private final RecommendationService service = new RecommendationService();
    private long proximoId = 1;

    private Movie filme(String titulo, int ano, double rating, Director diretor, Franchise franquia, Genre... generos) {
        Movie m = new Movie(titulo, ano, rating, diretor, franquia);
        m.setId(proximoId++);
        for (Genre g : generos) m.getGenres().add(g);
        return m;
    }

    private static void cast(Movie m, Actor ator, RoleType papel) {
        m.getCast().add(new MovieCast(m, ator, papel));
    }

    private static Registro reg(Movie m, double nota, boolean liked, int diasAtras) {
        return new Registro(m.getId(), nota, liked, LocalDate.now().minusDays(diasAtras), Instant.now());
    }

    @Test
    void cenarioPerfil21lucasbarrosQuebraBolhaDeNiroSemPerderRelevancia() {
        Genre crime = new Genre("Crime");
        Genre drama = new Genre("Drama");
        Genre thriller = new Genre("Suspense");
        Genre misterio = new Genre("Mistério");
        Genre acao = new Genre("Ação");
        Genre scifi = new Genre("Ficção científica");
        Genre animacao = new Genre("Animação");
        Genre faroeste = new Genre("Faroeste");

        Director scorsese = new Director("Martin Scorsese");
        Director mann = new Director("Michael Mann");
        Director fincher = new Director("David Fincher");
        Director lumet = new Director("Sidney Lumet");
        Director leone = new Director("Sergio Leone");
        Director frankenheimer = new Director("John Frankenheimer");
        Director tarantino = new Director("Quentin Tarantino");
        Director dePalma = new Director("Brian De Palma");
        Director levinson = new Director("Barry Levinson");
        Director howard = new Director("Ron Howard");
        Director avnet = new Director("Jon Avnet");
        Director scottMann = new Director("Scott Mann");
        Director villeneuve = new Director("Denis Villeneuve");
        Director miyazaki = new Director("Hayao Miyazaki");
        Director nolan = new Director("Christopher Nolan");

        Actor deNiro = new Actor("Robert De Niro");
        Actor pacino = new Actor("Al Pacino");
        Actor pesci = new Actor("Joe Pesci");
        Actor diCaprio = new Actor("Leonardo DiCaprio");
        Actor pitt = new Actor("Brad Pitt");
        Actor gyllenhaal = new Actor("Jake Gyllenhaal");
        Actor cruise = new Actor("Tom Cruise");
        Actor gosling = new Actor("Ryan Gosling");
        Actor eastwood = new Actor("Clint Eastwood");
        Actor fonda = new Actor("Henry Fonda");
        Actor craig = new Actor("Daniel Craig");

        // 5 sementes recentes exatas do caso real (seção 8)
        Movie dozeHomens = filme("12 Homens e uma Sentença", 1957, 8.5, lumet, null, drama);
        cast(dozeHomens, fonda, RoleType.PROTAGONIST);

        Movie bonsCompanheiros = filme("Os Bons Companheiros", 1990, 8.5, scorsese, null, crime, drama);
        cast(bonsCompanheiros, deNiro, RoleType.PROTAGONIST);
        cast(bonsCompanheiros, pesci, RoleType.SUPPORTING);

        Movie millennium = filme("Millennium", 2011, 7.4, fincher, null, thriller, misterio, crime);
        cast(millennium, craig, RoleType.PROTAGONIST);

        Movie infiltrados = filme("Os Infiltrados", 2006, 8.2, scorsese, null, crime, drama, thriller);
        cast(infiltrados, diCaprio, RoleType.PROTAGONIST);

        Movie fogoContraFogo = filme("Fogo Contra Fogo", 1995, 7.9, mann, null, crime, drama, acao);
        cast(fogoContraFogo, deNiro, RoleType.PROTAGONIST);
        cast(fogoContraFogo, pacino, RoleType.PROTAGONIST);

        // Favoritos históricos no diário (outras vertentes do gosto do usuário)
        Movie chegada = filme("A Chegada", 2016, 7.9, villeneuve, null, scifi, drama);
        Movie chihiro = filme("A Viagem de Chihiro", 2001, 8.5, miyazaki, null, animacao);
        Movie porUmPunhado = filme("Por um Punhado de Dólares", 1964, 7.8, leone, null, faroeste);
        cast(porUmPunhado, eastwood, RoleType.PROTAGONIST);

        // Candidatos da bolha De Niro / Scorsese (seção 8)
        Movie taxiDriver = filme("Taxi Driver", 1976, 8.2, scorsese, null, crime, drama);
        cast(taxiDriver, deNiro, RoleType.PROTAGONIST);

        Movie irlandes = filme("O Irlandês", 2019, 7.6, scorsese, null, crime, drama);
        cast(irlandes, deNiro, RoleType.PROTAGONIST);
        cast(irlandes, pacino, RoleType.PROTAGONIST);
        cast(irlandes, pesci, RoleType.SUPPORTING);

        Movie informante = filme("O Informante", 1999, 7.5, mann, null, drama, thriller);
        cast(informante, pacino, RoleType.PROTAGONIST);

        Movie duasFaces = filme("As Duas Faces da Lei", 2008, 6.0, avnet, null, crime, thriller);
        cast(duasFaces, deNiro, RoleType.PROTAGONIST);
        cast(duasFaces, pacino, RoleType.PROTAGONIST);

        Movie eraUmaVez = filme("Era Uma Vez na América", 1984, 8.4, leone, null, crime, drama);
        cast(eraUmaVez, deNiro, RoleType.PROTAGONIST);

        Movie ronin = filme("Ronin", 1998, 7.0, frankenheimer, null, crime, acao, thriller);
        cast(ronin, deNiro, RoleType.PROTAGONIST);

        Movie sleepers = filme("Sleepers", 1996, 7.6, levinson, null, crime, drama, thriller);
        cast(sleepers, deNiro, RoleType.PROTAGONIST);
        cast(sleepers, pitt, RoleType.SUPPORTING);

        Movie jackieBrown = filme("Jackie Brown", 1997, 7.4, tarantino, null, crime, drama);
        cast(jackieBrown, deNiro, RoleType.PROTAGONIST);

        Movie cortinaDeFogo = filme("Cortina de Fogo", 1991, 6.7, howard, null, acao, drama, thriller);
        cast(cortinaDeFogo, deNiro, RoleType.PROTAGONIST);

        Movie intocaveis = filme("Os Intocáveis", 1987, 7.8, dePalma, null, crime, drama);
        cast(intocaveis, deNiro, RoleType.PROTAGONIST);

        Movie desafioBronx = filme("Desafio no Bronx", 1993, 7.8, new Director("Robert De Niro"), null, crime, drama);
        cast(desafioBronx, deNiro, RoleType.PROTAGONIST);

        Movie onibus657 = filme("O Sequestro do Ônibus 657", 2015, 6.0, scottMann, null, crime, acao, thriller);
        cast(onibus657, deNiro, RoleType.PROTAGONIST);

        // Candidatos igualmente relevantes mas SEM Robert De Niro (Fincher, Mann, Lumet, Scorsese sem De Niro, históricos)
        Movie zodiaco = filme("Zodíaco", 2007, 7.5, fincher, null, crime, misterio, thriller);
        cast(zodiaco, gyllenhaal, RoleType.PROTAGONIST);

        Movie seven = filme("Seven: Os Sete Crimes Capitais", 1995, 8.4, fincher, null, crime, misterio, thriller);
        cast(seven, pitt, RoleType.PROTAGONIST);

        Movie colateral = filme("Colateral", 2004, 7.2, mann, null, crime, drama, thriller);
        cast(colateral, cruise, RoleType.PROTAGONIST);

        Movie umDiaDeCao = filme("Um Dia de Cão", 1975, 8.0, lumet, null, crime, drama);
        cast(umDiaDeCao, pacino, RoleType.PROTAGONIST);

        Movie ilhaDoMedo = filme("Ilha do Medo", 2010, 8.2, scorsese, null, thriller, misterio, drama);
        cast(ilhaDoMedo, diCaprio, RoleType.PROTAGONIST);

        Movie bladeRunner = filme("Blade Runner 2049", 2017, 7.6, villeneuve, null, scifi, drama);
        cast(bladeRunner, gosling, RoleType.PROTAGONIST);

        Movie sicario = filme("Sicario: Terra de Ninguém", 2015, 7.4, villeneuve, null, crime, thriller, acao);

        Movie duna = filme("Duna", 2021, 7.8, villeneuve, null, scifi, acao);

        Movie mononoke = filme("Princesa Mononoke", 1997, 8.3, miyazaki, null, animacao);

        Movie casteloAnimado = filme("O Castelo Animado", 2004, 8.4, miyazaki, null, animacao);

        Movie clubeDaLuta = filme("Clube da Luta", 1999, 8.4, fincher, null, drama, thriller);
        cast(clubeDaLuta, pitt, RoleType.PROTAGONIST);

        Movie oVeredito = filme("O Veredito", 1982, 7.5, lumet, null, drama);

        Movie tresHomens = filme("Três Homens em Conflito", 1966, 8.5, leone, null, faroeste);
        cast(tresHomens, eastwood, RoleType.PROTAGONIST);

        Movie amnesia = filme("Amnésia", 2000, 8.2, nolan, null, misterio, thriller);

        List<Movie> catalogo = new ArrayList<>(List.of(
                dozeHomens, bonsCompanheiros, millennium, infiltrados, fogoContraFogo,
                chegada, chihiro, porUmPunhado,
                taxiDriver, irlandes, informante, duasFaces, eraUmaVez, ronin, sleepers,
                jackieBrown, cortinaDeFogo, intocaveis, desafioBronx, onibus657,
                zodiaco, seven, clubeDaLuta, colateral, umDiaDeCao, oVeredito, ilhaDoMedo,
                bladeRunner, sicario, duna, mononoke, casteloAnimado, tresHomens, amnesia
        ));
        // Completa catálogo para IDF realista de Drama/Crime vs Sci-Fi/Animação/Faroeste
        for (int i = 0; i < 40; i++) {
            catalogo.add(filme("Drama Genérico " + i, 2005, 6.5, new Director("Outro " + i), null, drama));
        }

        MovieGraph grafo = new MovieGraph(catalogo);

        List<Registro> registros = List.of(
                reg(dozeHomens, 5.0, true, 1),
                reg(bonsCompanheiros, 4.5, false, 2),
                reg(millennium, 4.5, true, 3),
                reg(infiltrados, 4.5, true, 4),
                reg(fogoContraFogo, 5.0, true, 5),
                reg(chegada, 5.0, true, 40),
                reg(chihiro, 5.0, true, 55),
                reg(porUmPunhado, 4.5, true, 80)
        );
        List<Favorito> favoritos = List.of(
                new Favorito(true, "Robert De Niro"),
                new Favorito(false, "Michael Mann"),
                new Favorito(false, "David Fincher")
        );
        Entrada entrada = new Entrada(1L, registros, List.of(), null, favoritos, List.of());

        List<RecommendationResult> baseline = service.calcular(entrada, Ajustes.BASELINE, grafo);
        List<RecommendationResult> fase1 = service.calcular(entrada, Ajustes.PADRAO, grafo);

        List<Movie> filmesBase = baseline.stream().map(RecommendationResult::getMovie).toList();
        List<Movie> filmesFase1 = fase1.stream().map(RecommendationResult::getMovie).toList();

        long deNiroBase = contarAtor(filmesBase, "Robert De Niro");
        long deNiroFase1 = contarAtor(filmesFase1, "Robert De Niro");
        double ildBase = RecommendationEvaluator.calcularIld(filmesBase, grafo, null);
        double ildFase1 = RecommendationEvaluator.calcularIld(filmesFase1, grafo, null);

        System.out.println("=== CENÁRIO 21lucasbarros ===");
        System.out.printf("BASELINE (v1): De Niro=%d/12 | ILD=%.4f | Lista=%s%n",
                deNiroBase, ildBase, filmesBase.stream().map(Movie::getTitle).toList());
        System.out.printf("FASE 1  (v2): De Niro=%d/12 | ILD=%.4f | Lista=%s%n",
                deNiroFase1, ildFase1, filmesFase1.stream().map(Movie::getTitle).toList());

        assertEquals(12, filmesBase.size());
        assertEquals(12, filmesFase1.size());
        // Baseline realmente sofre com a bolha De Niro
        assertTrue(deNiroBase >= 7, "Baseline deveria reproduzir concentração do De Niro, veio " + deNiroBase);
        // Fase 1 quebra a bolha: no máximo 2 filmes protagonizados por De Niro e diversidade bem maior
        assertTrue(deNiroFase1 <= 2, "Fase 1 deveria conter no máximo 2 filmes do De Niro, veio " + deNiroFase1 + ": " + filmesFase1);
        assertTrue(ildFase1 > ildBase + 0.15, "ILD deveria subir significativamente: " + ildFase1 + " vs " + ildBase);
        // Nenhum drama genérico deveria furar a fila acima dos filmes reais
        assertTrue(filmesFase1.stream().noneMatch(m -> m.getTitle().startsWith("Drama Genérico")),
                "Nenhum filme genérico deveria superar candidatos reais: " + filmesFase1);
        // Preserva recomendações fortes de diretores favoritos e traz descobertas históricas
        assertTrue(filmesFase1.contains(bladeRunner) || filmesFase1.contains(mononoke) || filmesFase1.contains(tresHomens),
                "Deveria incluir recomendações ligadas às sementes históricas: " + filmesFase1);
        assertTrue(filmesFase1.stream().anyMatch(m -> m.getDirector() != null && m.getDirector().getName().equals("David Fincher")),
                "Deveria preservar afinidade com David Fincher: " + filmesFase1);
        // Nunca recomenda filmes já vistos
        Set<Long> vistos = Set.of(dozeHomens.getId(), bonsCompanheiros.getId(), millennium.getId(),
                infiltrados.getId(), fogoContraFogo.getId(), chegada.getId(), chihiro.getId(), porUmPunhado.getId());
        assertTrue(filmesFase1.stream().noneMatch(m -> vistos.contains(m.getId())));
    }

    @Test
    void simulacaoTemporal8020ComparaBaselineContraFase1EAblacoes() {
        Random rnd = new Random(2026);
        List<Genre> generos = List.of(
                new Genre("Drama"), new Genre("Crime"), new Genre("Suspense"),
                new Genre("Ficção científica"), new Genre("Comédia"), new Genre("Animação"),
                new Genre("Faroeste"), new Genre("Terror"), new Genre("Romance"), new Genre("Ação")
        );

        // 8 clusters temáticos (cada um com diretores, atores recorrentes e gêneros próprios)
        List<List<Movie>> clusters = new ArrayList<>();
        List<Movie> catalogo = new ArrayList<>();
        List<Actor> estrelasPorCluster = new ArrayList<>();
        List<Director> diretoresPorCluster = new ArrayList<>();

        for (int c = 0; c < 8; c++) {
            List<Movie> filmesCluster = new ArrayList<>();
            Actor estrela = new Actor("Estrela Cluster " + c);
            estrelasPorCluster.add(estrela);
            Director dirPrincipal = new Director("Diretor Auteur " + c);
            diretoresPorCluster.add(dirPrincipal);
            List<Director> dirsCluster = new ArrayList<>(List.of(dirPrincipal));
            for (int d = 1; d < 5; d++) dirsCluster.add(new Director("Diretor " + c + "_" + d));
            List<Actor> atoresCluster = new ArrayList<>(List.of(estrela));
            for (int a = 1; a < 10; a++) atoresCluster.add(new Actor("Ator " + c + "_" + a));

            Genre g1 = generos.get(c % generos.size());
            Genre g2 = generos.get((c + 1) % generos.size());

            for (int f = 0; f < 35; f++) {
                Director dir = f < 10 ? dirPrincipal : dirsCluster.get(1 + (f % (dirsCluster.size() - 1)));
                double nota = 6.2 + rnd.nextDouble() * 2.5;
                Movie m = filme("C" + c + "_F" + f, 1970 + (f * 2) % 55, nota, dir, null, g1, g2);
                // Estrela aparece em 14 filmes do cluster (simula ator prolífico gerando bolha)
                if (f < 14) {
                    cast(m, estrela, RoleType.PROTAGONIST);
                    cast(m, atoresCluster.get(1 + (f % 8)), RoleType.SUPPORTING);
                } else {
                    cast(m, atoresCluster.get(1 + (f % 8)), RoleType.PROTAGONIST);
                    cast(m, atoresCluster.get(1 + ((f + 3) % 8)), RoleType.SUPPORTING);
                }
                filmesCluster.add(m);
                catalogo.add(m);
            }
            clusters.add(filmesCluster);
        }

        // 25 usuários realistas: cada um gosta de 3 clusters (1 fase recente + 2 gostos históricos)
        Map<Long, List<Long>> curtidasGrafo = new HashMap<>();
        List<UsuarioHistorico> usuarios = new ArrayList<>();
        LocalDate hoje = LocalDate.now();

        for (long u = 1; u <= 25; u++) {
            int cRecente = (int) (u % 8);
            int cHist1 = (int) ((u + 2) % 8);
            int cHist2 = (int) ((u + 5) % 8);

            List<Movie> poolHistorico = new ArrayList<>();
            poolHistorico.addAll(clusters.get(cHist1));
            poolHistorico.addAll(clusters.get(cHist2));
            Collections.shuffle(poolHistorico, rnd);

            List<Movie> poolRecente = new ArrayList<>(clusters.get(cRecente));
            Collections.shuffle(poolRecente, rnd);

            // Monta diário de 40 filmes em ordem cronológica:
            // - Primeiros 26: mistura dos clusters históricos
            // - Próximos 6 (fim dos 80%): "maratona" recente no cluster cRecente (criando a bolha!)
            // - Últimos 8 (20% futuros): usuário volta a assistir filmes dos 3 clusters que ama
            List<Registro> diario = new ArrayList<>();
            List<Long> curtidosDoUsuario = new ArrayList<>();
            int dia = 200;

            for (int i = 0; i < 26; i++) {
                Movie m = poolHistorico.get(i);
                double nota = (i % 5 == 0) ? 2.0 : (4.0 + (i % 2) * 0.5);
                boolean liked = nota >= 4.0;
                diario.add(new Registro(m.getId(), nota, liked, hoje.minusDays(dia), Instant.now()));
                if (liked) curtidosDoUsuario.add(m.getId());
                dia -= 5;
            }
            // Maratona recente (6 filmes seguidos do cluster recente, incluindo vários com a Estrela)
            int recIdx = 0;
            for (int i = 0; i < 6; i++) {
                Movie m = poolRecente.get(recIdx++);
                diario.add(new Registro(m.getId(), 4.5, true, hoje.minusDays(dia), Instant.now()));
                curtidosDoUsuario.add(m.getId());
                dia -= 2;
            }
            // Futuro (20%): 3 do cluster recente + 5 dos clusters históricos
            for (int i = 0; i < 3; i++) {
                Movie m = poolRecente.get(recIdx++);
                diario.add(new Registro(m.getId(), 4.5, true, hoje.minusDays(dia), Instant.now()));
                curtidosDoUsuario.add(m.getId());
                dia -= 2;
            }
            for (int i = 26; i < 31; i++) {
                Movie m = poolHistorico.get(i);
                diario.add(new Registro(m.getId(), 4.5, true, hoje.minusDays(dia), Instant.now()));
                curtidosDoUsuario.add(m.getId());
                dia -= 2;
            }

            curtidasGrafo.put(u, curtidosDoUsuario);
            List<Favorito> favs = List.of(
                    new Favorito(true, estrelasPorCluster.get(cRecente).getName()),
                    new Favorito(false, diretoresPorCluster.get(cRecente).getName())
            );
            usuarios.add(new UsuarioHistorico(u, diario, List.of(), null, favs, List.of()));
        }

        MovieGraph grafo = new MovieGraph(catalogo, curtidasGrafo);
        RecommendationEvaluator evaluator = new RecommendationEvaluator(service);
        CorteTemporalProporcional corte8020 = new CorteTemporalProporcional(0.80, 20);

        Comparacao comp = evaluator.comparar(usuarios, grafo, Ajustes.BASELINE, Ajustes.PADRAO, corte8020, 12, 100);
        Metricas base = comp.baseline();
        Metricas nova = comp.novaVersao();

        // Ablação individual de cada melhoria da Fase 1
        Metricas soMmr = evaluator.avaliar(usuarios, grafo,
                new Ajustes(RecommendationEngine.Opcoes.BASELINE, Set.of(), true, true, false), corte8020, 12, 100);
        Metricas soSementes = evaluator.avaliar(usuarios, grafo,
                new Ajustes(RecommendationEngine.Opcoes.BASELINE, Set.of(), true, false, true), corte8020, 12, 100);
        Metricas soFavoritos = evaluator.avaliar(usuarios, grafo,
                new Ajustes(RecommendationEngine.Opcoes.PADRAO, Set.of(), true, false, false), corte8020, 12, 100);

        System.out.println("=== SIMULAÇÃO TEMPORAL 80/20 (25 perfis) ===");
        imprimirLinha("BASELINE      ", base);
        imprimirLinha("+MMR          ", soMmr);
        imprimirLinha("+Sementes Híb.", soSementes);
        imprimirLinha("+Favoritos    ", soFavoritos);
        imprimirLinha("FASE 1 TOTAL  ", nova);

        assertEquals(25, base.pessoasAvaliadas());
        assertEquals(25, nova.pessoasAvaliadas());
        // Diversidade, novidade e quebra da concentração de ator melhoram de forma expressiva
        assertTrue(nova.diversidadeIntraLista() > base.diversidadeIntraLista() + 0.10,
                "ILD deveria aumentar expressivamente: " + nova.diversidadeIntraLista() + " vs " + base.diversidadeIntraLista());
        assertTrue(nova.maxMesmoAtorPrincipal() <= 2.2 && nova.maxMesmoAtorPrincipal() < base.maxMesmoAtorPrincipal() - 2.0,
                "Concentração de ator principal deveria cair drasticamente: " + nova.maxMesmoAtorPrincipal() + " vs " + base.maxMesmoAtorPrincipal());
        assertTrue(nova.novidade() >= base.novidade(),
                "Novidade deveria se manter ou melhorar: " + nova.novidade() + " vs " + base.novidade());
        // Relevância global (Precision@12 e Recall@12) cresce mesmo saindo da bolha!
        assertTrue(nova.precisionEmK() >= base.precisionEmK(),
                "Precision@12 deveria se manter ou melhorar: " + nova.precisionEmK() + " vs " + base.precisionEmK());
        assertTrue(nova.recallEmK() >= base.recallEmK(),
                "Recall@12 deveria se manter ou melhorar: " + nova.recallEmK() + " vs " + base.recallEmK());
        // NDCG@12 permanece competitivo (sem colapso de ordenação ao diversificar)
        assertTrue(nova.ndcgEmK() >= base.ndcgEmK() - 0.015,
                "NDCG@12 não deveria degradar significativamente: " + nova.ndcgEmK() + " vs " + base.ndcgEmK());
    }

    private static void imprimirLinha(String rotulo, Metricas m) {
        System.out.printf("%s: P@12=%.4f R@12=%.4f NDCG@12=%.4f Hit=%.4f MRR=%.4f ILD=%.4f Cov=%.4f Nov=%.4f MaxAtor=%.2f MaxDir=%.2f%n",
                rotulo, m.precisionEmK(), m.recallEmK(), m.ndcgEmK(), m.acertoEmK(), m.mrr(),
                m.diversidadeIntraLista(), m.coberturaDoCatalogo(), m.novidade(),
                m.maxMesmoAtorPrincipal(), m.maxMesmoDiretor());
    }

    @Test
    void pipelineCompletoFase1MantemDesempenhoEmCatalogoDe20MilFilmes() {
        Random sorteio = new Random(99);
        List<Genre> generos = new ArrayList<>();
        for (int i = 0; i < 19; i++) generos.add(new Genre("Gênero " + i));
        List<Director> diretores = new ArrayList<>();
        for (int i = 0; i < 3000; i++) diretores.add(new Director("Diretor " + i));
        List<Actor> atores = new ArrayList<>();
        for (int i = 0; i < 20000; i++) atores.add(new Actor("Ator " + i));

        List<Movie> catalogo = new ArrayList<>(20000);
        for (int i = 0; i < 20000; i++) {
            Movie m = filme("Filme " + i, 1950 + sorteio.nextInt(76), 5.0 + sorteio.nextDouble() * 4.0,
                    diretores.get(sorteio.nextInt(diretores.size())), null,
                    generos.get(0), generos.get(sorteio.nextInt(generos.size())), generos.get(sorteio.nextInt(generos.size())));
            for (int a = 0; a < 8; a++) {
                cast(m, atores.get(sorteio.nextInt(atores.size())), a < 3 ? RoleType.PROTAGONIST : RoleType.SUPPORTING);
            }
            catalogo.add(m);
        }

        MovieGraph grafo = new MovieGraph(catalogo);
        // Usuário com diário grande (240 filmes) e favoritos
        List<Registro> diario = new ArrayList<>(240);
        for (int i = 0; i < 240; i++) {
            double nota = i % 10 == 0 ? 1.5 : (3.5 + (i % 4) * 0.5);
            diario.add(reg(catalogo.get(i * 50), nota, nota >= 4.5, i + 1));
        }
        List<Favorito> favoritos = List.of(
                new Favorito(true, atores.get(0).getName()),
                new Favorito(false, diretores.get(0).getName())
        );
        Entrada entrada = new Entrada(1L, diario, List.of(), null, favoritos, List.of());

        // Aquece JIT
        for (int i = 0; i < 3; i++) service.calcular(entrada, Ajustes.PADRAO, grafo);

        long inicio = System.nanoTime();
        List<RecommendationResult> res = service.calcular(entrada, Ajustes.PADRAO, grafo);
        long ms = (System.nanoTime() - inicio) / 1_000_000;
        System.out.println("Pipeline completo Fase 1 (20 mil filmes, diário 240): " + ms + " ms");

        assertEquals(12, res.size());
        assertTrue(ms < 500, "Pipeline completo demorou " + ms + " ms");
    }

    private static long contarAtor(List<Movie> filmes, String nomeAtor) {
        return filmes.stream()
                .filter(f -> f.getCast().stream()
                        .anyMatch(c -> c.getRole() == RoleType.PROTAGONIST
                                && c.getActor().getName().equalsIgnoreCase(nomeAtor)))
                .count();
    }
}
