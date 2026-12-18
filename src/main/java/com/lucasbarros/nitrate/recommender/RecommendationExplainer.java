package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.graph.ConnectionType;
import com.lucasbarros.nitrate.recommender.ExplanationFactor.Chronology;
import com.lucasbarros.nitrate.recommender.hybrid.KeywordTranslator;
import com.lucasbarros.nitrate.recommender.hybrid.UserTasteProfile;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Gera justificativas personalizadas, naturais e determinísticas para cada recomendação,
 * baseadas estritamente nos fatores reais que contribuíram para a pontuação do filme.
 *
 * Princípios:
 * - Não altera pontuação, ordenação nem seleção dos filmes (atua apenas na explicação final).
 * - Não inventa preferências nem confunde "assistiu" com "gostou".
 * - Só afirma afinidade recorrente com diretor/ator/gênero quando há suporte real no perfil/diário.
 * - Combina dois fatores fortes numa mesma explicação fluida quando ambos contribuíram de forma relevante.
 * - Varia estruturas e aberturas ao longo da lista para evitar cards repetitivos consecutivos.
 */
public class RecommendationExplainer {

    // Segundo fator só entra na narrativa combinada se tiver peso expressivo frente ao principal
    private static final double RAZAO_MINIMA_SEGUNDO_FATOR = 0.35;
    // Mínimo de usuários em comum para citar um filme âncora específico em CO_LIKED (abaixo disso, explica como descoberta coletiva)
    public static final int MIN_SUPORTE_CO_LIKED_REFERENCIA = 5;
    private static final int MAX_TAMANHO_FRASE = 210;
    private static final int JANELA_TEMPLATES = 16;
    private static final int JANELA_ABERTURAS = 4;

    /** Força factual do sinal do usuário na semente que originou a recomendação. */
    public enum NivelSinal {
        ADOROU,       // nota 5.0 ou (nota >= 4.5 com curtida)
        AVALIOU_BEM,  // nota >= 3.5 ou curtida
        QUESTIONARIO, // marcado no onboarding ("já vi e gostei")
        ASSISTIU      // registrado sem nota e sem curtida (semente reserva)
    }

    /** Contexto real do usuário usado apenas para calibrar o tom e a precisão das frases. */
    public record Contexto(
            Map<Long, NivelSinal> sinaisPorFilme,
            PersonAffinityProfile perfil,
            Map<Long, String> motivoQuestionarioPorFilme,
            UserTasteProfile perfilHibrido
    ) {
        public static final Contexto VAZIO = new Contexto(Map.of(), PersonAffinityProfile.VAZIO, Map.of(), null);

        public Contexto(Map<Long, NivelSinal> sinaisPorFilme,
                        PersonAffinityProfile perfil,
                        Map<Long, String> motivoQuestionarioPorFilme) {
            this(sinaisPorFilme, perfil, motivoQuestionarioPorFilme, null);
        }

        public int filmesPositivosDiretor(String nome) {
            if (perfilHibrido != null) {
                return perfilHibrido.positiveMoviesWithDirector(null, null, nome);
            }
            return perfil == null ? 0 : perfil.filmesPositivosDiretor(nome);
        }

        public int filmesPositivosAtor(String nome) {
            if (perfilHibrido != null) {
                return perfilHibrido.positiveMoviesWithActor(null, null, nome);
            }
            return perfil == null ? 0 : perfil.filmesPositivosAtor(nome);
        }

        public int filmesPositivosGenero(String nome) {
            if (perfilHibrido != null) {
                return perfilHibrido.positiveMoviesWithGenre(nome);
            }
            return perfil == null ? 0 : perfil.filmesPositivosGenero(nome);
        }

        public NivelSinal sinalMaisForte(List<Long> movieIds) {
            if (movieIds == null || movieIds.isEmpty()) return NivelSinal.AVALIOU_BEM;
            NivelSinal melhor = null;
            for (Long id : movieIds) {
                NivelSinal s = sinaisPorFilme.get(id);
                if (s == null) continue;
                if (melhor == null || prioridade(s) > prioridade(melhor)) {
                    melhor = s;
                }
            }
            return melhor == null ? NivelSinal.AVALIOU_BEM : melhor;
        }

        private static int prioridade(NivelSinal s) {
            return switch (s) {
                case ADOROU -> 4;
                case AVALIOU_BEM -> 3;
                case QUESTIONARIO -> 2;
                case ASSISTIU -> 1;
            };
        }
    }

    private record Variante(String id, String abertura, String texto) {}

    /**
     * Decora a lista final (já ordenada e diversificada) com justificativas personalizadas,
     * preservando intactos filmes, pontuações, ordem e lista legada de reasons.
     */
    public List<RecommendationResult> explicar(List<RecommendationResult> resultados, Contexto contexto) {
        if (resultados == null || resultados.isEmpty()) return List.of();
        Contexto ctx = contexto == null ? Contexto.VAZIO : contexto;

        Deque<String> templatesRecentes = new ArrayDeque<>();
        Deque<String> aberturasRecentes = new ArrayDeque<>();
        Set<String> iniciosUsados = new HashSet<>();
        List<RecommendationResult> explicados = new ArrayList<>(resultados.size());

        for (int i = 0; i < resultados.size(); i++) {
            RecommendationResult r = resultados.get(i);
            String texto = explicarItem(r, ctx, i, templatesRecentes, aberturasRecentes, iniciosUsados);
            explicados.add(r.withExplanation(texto));
        }
        return explicados;
    }

    /** Gera explicações variadas para sugestões vindas diretamente do questionário (sem diário). */
    public String explicarQuestionario(List<String> motivosQuestionario, Long movieId, int indice,
                                       Deque<String> templatesRecentes, Deque<String> aberturasRecentes) {
        return explicarQuestionario(motivosQuestionario, movieId, indice, templatesRecentes, aberturasRecentes, null);
    }

    private String explicarQuestionario(List<String> motivosQuestionario, Long movieId, int indice,
                                        Deque<String> templatesRecentes, Deque<String> aberturasRecentes,
                                        Set<String> iniciosUsados) {
        String principal = (motivosQuestionario == null || motivosQuestionario.isEmpty())
                ? null
                : motivosQuestionario.get(0);
        String segundo = (motivosQuestionario != null && motivosQuestionario.size() > 1)
                ? motivosQuestionario.get(1)
                : null;

        List<Variante> opcoes = new ArrayList<>();
        if (principal != null && segundo != null && !principal.equalsIgnoreCase(segundo)) {
            opcoes.add(new Variante("quiz-2a", "combinacao",
                    "Combina " + principal + " e " + segundo + ", duas das preferências que você marcou ao começar."));
            opcoes.add(new Variante("quiz-2b", "escolha",
                    "Escolhido para o seu perfil inicial por reunir " + principal + " com um toque de " + segundo + "."));
            opcoes.add(new Variante("quiz-2c", "perfil",
                    "Conversa diretamente com o que você indicou curtir: " + principal + " e " + segundo + "."));
        } else if (principal != null) {
            opcoes.add(new Variante("quiz-1a", "perfil",
                    "Selecionado a partir do seu perfil inicial por conversar com seu interesse por " + principal + "."));
            opcoes.add(new Variante("quiz-1b", "combinacao",
                    "Entrou nas suas primeiras sugestões por alinhar-se à sua escolha por " + principal + "."));
            opcoes.add(new Variante("quiz-1c", "destaque",
                    "Uma boa porta de entrada no catálogo para quem marcou interesse em " + principal + "."));
        } else {
            opcoes.add(new Variante("quiz-0a", "destaque",
                    "Um dos títulos em destaque no Nitrate para começar a montar suas recomendações."));
        }
        return escolherVariante(opcoes, movieId, indice, templatesRecentes, aberturasRecentes, iniciosUsados);
    }

    private String explicarItem(RecommendationResult resultado,
                                Contexto ctx,
                                int indice,
                                Deque<String> templatesRecentes,
                                Deque<String> aberturasRecentes,
                                Set<String> iniciosUsados) {
        Movie filme = resultado.getMovie();
        Long movieId = filme.getId();
        List<ExplanationFactor> fatores = resultado.getFactors();
        String motivoQuiz = ctx.motivoQuestionarioPorFilme().get(movieId);

        if (fatores == null || fatores.isEmpty()) {
            // Caso sem fatores do grafo (ex.: fallback vindo do TasteMatcher / garantirGosto)
            if (resultado.getExplanation() != null && !resultado.getExplanation().isBlank()) {
                return resultado.getExplanation();
            }
            if (motivoQuiz != null) {
                return explicarQuestionario(List.of(motivoQuiz), movieId, indice, templatesRecentes, aberturasRecentes, iniciosUsados);
            }
            if (resultado.getReasons() != null && !resultado.getReasons().isEmpty()) {
                return capitalizar(resultado.getReasons().get(0)) + ".";
            }
            return "Sugerido a partir das relações do seu histórico no Nitrate.";
        }

        ExplanationFactor[] par = selecionarParFatores(fatores);
        ExplanationFactor principal = par[0];
        ExplanationFactor secundario = par[1];

        List<Variante> variantes;
        if (secundario != null) {
            variantes = variantesCombinadas(principal, secundario, ctx);
        } else if (motivoQuiz != null && principal.type() != ConnectionType.FRANCHISE) {
            variantes = variantesComQuestionario(principal, motivoQuiz, ctx);
        } else {
            variantes = variantesSimples(principal, ctx);
        }

        if (variantes.isEmpty()) {
            variantes = variantesSimples(principal, ctx);
        }

        return escolherVariante(variantes, movieId, indice, templatesRecentes, aberturasRecentes, iniciosUsados);
    }

    /**
     * Escolhe o par (principal, secundario) mais informativo e verificável entre os fatores
     * que realmente contribuíram para a pontuação. Prioriza conexões concretas (DIRECTOR + ACTOR,
     * FRANCHISE) sobre keywords abstratas ou gêneros amplos.
     */
    private ExplanationFactor[] selecionarParFatores(List<ExplanationFactor> fatores) {
        ExplanationFactor topo = fatores.get(0);
        double maxContrib = topo.contribution();
        if (fatores.size() < 2 || maxContrib <= 0.0) {
            return new ExplanationFactor[]{topo, null};
        }

        ExplanationFactor bestDir = null;
        ExplanationFactor bestAct = null;
        ExplanationFactor bestFra = null;
        ExplanationFactor bestCol = null;
        ExplanationFactor bestThm = null;
        ExplanationFactor bestGen = null;

        for (ExplanationFactor f : fatores) {
            if (f.contribution() <= 0.0) continue;
            switch (f.type()) {
                case DIRECTOR -> { if (bestDir == null) bestDir = f; }
                case ACTOR -> { if (bestAct == null) bestAct = f; }
                case FRANCHISE -> { if (bestFra == null) bestFra = f; }
                case CO_LIKED -> { if (bestCol == null) bestCol = f; }
                case KEYWORD_THEME -> {
                    if (bestThm == null && f.attribute() != null && !f.attribute().isBlank()) bestThm = f;
                }
                case GENRE -> {
                    if (bestGen == null && f.attribute() != null && !f.attribute().isBlank()) bestGen = f;
                }
                default -> { }
            }
        }

        boolean dirRelevante = bestDir != null && (bestDir.contribution() >= maxContrib * 0.18 || bestDir.favoriteDeclared());
        boolean actRelevante = bestAct != null && (bestAct.contribution() >= maxContrib * 0.18 || bestAct.favoriteDeclared());
        boolean actParaDupla = bestAct != null && (actRelevante
                || (bestAct.actorRoleInCandidate() == RoleType.PROTAGONIST && bestAct.contribution() >= maxContrib * 0.10));
        boolean fraRelevante = bestFra != null && (bestFra == topo || bestFra.contribution() >= maxContrib * 0.22);
        boolean colRelevante = bestCol != null && bestCol.contribution() >= maxContrib * 0.25;
        boolean colForte = colRelevante && ehCoLikedComReferenciaForte(bestCol);
        boolean thmRelevante = bestThm != null && bestThm.contribution() >= maxContrib * 0.18;
        boolean genRelevante = bestGen != null && bestGen.contribution() >= maxContrib * 0.18;

        // 1. Parceria/encontro Diretor + Ator (sempre vence Diretor/Ator + keyword abstrata)
        if (dirRelevante && actParaDupla) {
            return new ExplanationFactor[]{bestDir, bestAct};
        }
        // 2. Franquia (opcionalmente acompanhada de diretor ou ator relevante)
        if (fraRelevante) {
            if (dirRelevante) return new ExplanationFactor[]{bestFra, bestDir};
            if (actRelevante) return new ExplanationFactor[]{bestFra, bestAct};
            return new ExplanationFactor[]{bestFra, null};
        }
        // 3. Diretor + melhor complemento (CO_LIKED forte, tema concreto ou gênero)
        if (dirRelevante) {
            ExplanationFactor comp = melhorComplemento(bestDir, colForte ? bestCol : null, thmRelevante ? bestThm : null, genRelevante ? bestGen : null);
            return new ExplanationFactor[]{bestDir, comp};
        }
        // 4. Ator + melhor complemento (tema concreto, gênero ou CO_LIKED forte)
        if (actRelevante) {
            ExplanationFactor comp = melhorComplemento(bestAct, thmRelevante ? bestThm : null, genRelevante ? bestGen : null, colForte ? bestCol : null);
            return new ExplanationFactor[]{bestAct, comp};
        }
        // 5. CO_LIKED (se tiver suporte fraco, não associa um único filme; pode complementar com tema/gênero)
        if (colRelevante) {
            ExplanationFactor comp = melhorComplemento(bestCol, thmRelevante ? bestThm : null, genRelevante ? bestGen : null, null);
            return new ExplanationFactor[]{bestCol, comp};
        }

        return new ExplanationFactor[]{topo, selecionarFatorSecundario(fatores, topo)};
    }

    private static ExplanationFactor melhorComplemento(ExplanationFactor principal, ExplanationFactor... opcoes) {
        ExplanationFactor melhor = null;
        for (ExplanationFactor f : opcoes) {
            if (f == null || f.type() == principal.type()) continue;
            if (f.contribution() < principal.contribution() * RAZAO_MINIMA_SEGUNDO_FATOR) continue;
            if (melhor == null || f.contribution() > melhor.contribution()) {
                melhor = f;
            }
        }
        return melhor;
    }

    private static boolean ehCoLikedComReferenciaForte(ExplanationFactor col) {
        if (col == null || col.sourceTitles() == null || col.sourceTitles().isEmpty()) return false;
        // supportCount == 0 indica fator legado (MovieGraph) sem contagem de usuários em comum
        return col.supportCount() == 0 || col.supportCount() >= MIN_SUPORTE_CO_LIKED_REFERENCIA;
    }

    private ExplanationFactor selecionarFatorSecundario(List<ExplanationFactor> fatores, ExplanationFactor principal) {
        if (fatores.size() < 2 || principal.contribution() <= 0) return null;
        for (int i = 1; i < Math.min(4, fatores.size()); i++) {
            ExplanationFactor cand = fatores.get(i);
            if (cand.contribution() < principal.contribution() * RAZAO_MINIMA_SEGUNDO_FATOR) {
                break;
            }
            // Permite combinar 2 gêneros ou 2 tipos distintos (evita listar 2 atores soltos de forma cansativa)
            if (cand.type() != principal.type() || principal.type() == ConnectionType.GENRE) {
                return cand;
            }
        }
        return null;
    }

    // ==================== JUSTIFICATIVAS DE FATOR ÚNICO ====================

    private List<Variante> variantesSimples(ExplanationFactor f, Contexto ctx) {
        return switch (f.type()) {
            case DIRECTOR -> variantesDiretor(f, ctx);
            case ACTOR -> variantesAtor(f, ctx);
            case GENRE -> variantesGenero(f, null, ctx);
            case FRANCHISE -> variantesFranquia(f, ctx);
            case CO_LIKED -> variantesCoLiked(f, ctx);
            case KEYWORD_THEME -> variantesTema(f, ctx);
            case TASTE_NEIGHBORS -> variantesVizinhos(f, ctx);
        };
    }

    private List<Variante> variantesTema(ExplanationFactor f, Contexto ctx) {
        String tema = f.attribute();
        List<String> srcs = titulosLimpos(f.sourceTitles());
        String origens = listarTitulos(srcs);
        boolean temOrigens = !srcs.isEmpty();
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean multiplas = srcs.size() > 1;
        List<Variante> v = new ArrayList<>();
        if (tema == null || tema.isBlank()) {
            v.add(new Variante("thm-0", "atmosfera",
                    temOrigens
                            ? "Clima e temas muito próximos aos de " + origens + "."
                            : "Conversa com a atmosfera dos filmes mais fortes do seu diário."));
            return v;
        }
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("thm-w1", "atmosfera",
                    "Segue a mesma temática de " + tema + " presente em " + origens + ", registrado no seu diário."));
            return v;
        }
        if (!temOrigens) {
            v.add(new Variante("thm-no1", "atmosfera",
                    "Mergulha em " + tema + ", um fio temático que costuma render notas altas no seu diário."));
            v.add(new Variante("thm-no2", "descoberta",
                    "Aposta em " + tema + " — um território que conversa direto com o seu histórico."));
            return v;
        }
        if (KeywordTranslator.canOpenSentence(tema)) {
            v.add(new Variante("thm-1", "atmosfera",
                    capitalizar(tema) + " na mesma sintonia que se destacou em " + origens + ", que você " + verboPositivo(sinal, multiplas) + " no diário."));
        } else {
            v.add(new Variante("thm-1", "atmosfera",
                    "Explora " + tema + " na mesma sintonia de " + origens + ", que você " + verboPositivo(sinal, multiplas) + " no diário."));
        }
        v.add(new Variante("thm-2", "conexao",
                "Dialoga de perto com " + origens + " pelo foco em " + tema + ", um tema que tem funcionado no seu histórico."));
        v.add(new Variante("thm-3", "descoberta",
                "Compartilha o foco em " + tema + " com " + origens + ", " + (multiplas ? "títulos" : "título") + " que você " + verboPositivo(sinal, multiplas) + "."));
        v.add(new Variante("thm-4", "clima",
                "Se " + origens + " te prendeu, este aborda " + tema + " sob outro ângulo."));
        return v;
    }

    private List<Variante> variantesVizinhos(ExplanationFactor f, Contexto ctx) {
        List<Variante> v = new ArrayList<>();
        v.add(new Variante("viz-1", "comunidade",
                "Muito bem avaliado por pessoas no Nitrate que avaliam filmes de forma parecida com você."));
        v.add(new Variante("viz-2", "afinidade",
                "Descoberta recorrente entre cinéfilos que dividem várias das suas notas mais altas por aqui."));
        v.add(new Variante("viz-3", "conexao",
                "Aparece com boas avaliações nos diários de quem compartilha sintonia com o seu gosto cinematográfico."));
        v.add(new Variante("viz-4", "historico",
                "Escolha frequente de pessoas que gostaram de vários dos mesmos títulos que se destacaram no seu diário."));
        v.add(new Variante("viz-5", "descoberta",
                "Recomendado por padrões de gosto compartilhados: muito elogiado por perfis com histórico parecido com o seu."));
        return v;
    }

    private List<Variante> variantesDiretor(ExplanationFactor f, Contexto ctx) {
        String diretor = f.attribute();
        List<String> srcs = titulosLimpos(f.sourceTitles());
        String origens = listarTitulos(srcs);
        boolean temOrigens = !srcs.isEmpty();
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean multiplasOrigens = srcs.size() > 1;
        boolean afinidadeComprovada = f.favoriteDeclared() || ctx.filmesPositivosDiretor(diretor) >= 2;

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU && temOrigens) {
            v.add(new Variante("dir-w1", "direcao",
                    "Também dirigido por " + diretor + ", o mesmo nome por trás de " + origens + ", que está no seu diário."));
            v.add(new Variante("dir-w2", "pessoa",
                    diretor + " assina a direção aqui e em " + origens + ", título que você registrou recentemente."));
            return v;
        }

        if (f.favoriteDeclared()) {
            if (!temOrigens) {
                v.add(new Variante("dir-fav0a", "pessoa",
                        diretor + " está entre os seus diretores favoritos — ótima porta para mergulhar na filmografia."));
                v.add(new Variante("dir-fav0b", "direcao",
                        "Obra marcante de " + diretor + ", um dos nomes que você destacou nos seus favoritos."));
                return v;
            }
            v.add(new Variante("dir-fav1", "pessoa",
                    diretor + " está entre os seus favoritos — e depois da ótima resposta a " + origens + ", vale muito conferir este trabalho."));
            v.add(new Variante("dir-fav2", "direcao",
                    "Outro capítulo imperdível na filmografia de " + diretor + ", seguindo a mesma força autoral de " + origens + "."));
            v.add(new Variante("dir-fav3", "voce",
                    "Nome favorito do seu perfil, " + diretor + " entrega aqui mais uma obra na trilha do que funcionou em " + origens + "."));
            v.add(new Variante("dir-fav4", "clima",
                    "Uma ótima chance de revisitar o estilo marcante de " + diretor + " além de " + origens + "."));
        } else if (afinidadeComprovada && temOrigens) {
            v.add(new Variante("dir-af1", "voce",
                    "O cinema de " + diretor + " já rendeu ótimas notas suas em " + origens + " — ótimo próximo passo na filmografia."));
            v.add(new Variante("dir-af2", "direcao",
                    "Dirigido por " + diretor + ", um nome que tem funcionado muito bem no seu diário desde " + origens + "."));
            v.add(new Variante("dir-af3", "pessoa",
                    diretor + " volta atrás das câmeras seguindo uma trilha que já conquistou boas avaliações suas em " + origens + "."));
            v.add(new Variante("dir-af4", "clima",
                    "Mais uma faceta interessante da direção de " + diretor + " para quem curtiu " + origens + "."));
        } else if (sinal == NivelSinal.ADOROU && temOrigens) {
            v.add(new Variante("dir-1a", "voce",
                    "Depois da ótima nota que você deu em " + origens + ", vale muito conhecer outro trabalho de " + diretor + "."));
            v.add(new Variante("dir-1b", "direcao",
                    "Assinado por " + diretor + ", o mesmo nome por trás de " + origens + " — um dos destaques do seu diário."));
            v.add(new Variante("dir-1c", "pessoa",
                    diretor + " também está por trás de " + origens + ", e aqui traz outra obra à altura do que chamou sua atenção."));
            v.add(new Variante("dir-1d", "clima",
                    "Se " + origens + " te marcou, vale conferir outra obra dirigida por " + diretor + " com a mesma assinatura."));
        } else if (sinal == NivelSinal.QUESTIONARIO && temOrigens) {
            v.add(new Variante("dir-q1", "direcao",
                    "Compartilha a direção de " + diretor + " com " + origens + ", um dos filmes que você marcou no perfil inicial."));
            v.add(new Variante("dir-q2", "pessoa",
                    diretor + " também dirigiu " + origens + ", escolha do seu questionário — boa porta para seguir por esse estilo."));
        } else if (temOrigens) {
            v.add(new Variante("dir-b1", "direcao",
                    "Mesma direção de " + diretor + " que você aprovou em " + origens + ", abrindo outro lado do cineasta."));
            v.add(new Variante("dir-b2", "pessoa",
                    diretor + " volta à direção aqui, criando uma ponte direta com a boa experiência que você teve em " + origens + "."));
            v.add(new Variante("dir-b3", "clima",
                    "Ligado diretamente a " + origens + " pela assinatura de " + diretor + " atrás das câmeras."));
        } else {
            v.add(new Variante("dir-raw", "direcao",
                    "Dirigido por " + diretor + ", um nome bem alinhado ao seu histórico."));
        }
        return v;
    }

    private List<Variante> variantesAtor(ExplanationFactor f, Contexto ctx) {
        String ator = f.attribute();
        List<String> srcs = titulosLimpos(f.sourceTitles());
        String origens = listarTitulos(srcs);
        boolean temOrigens = !srcs.isEmpty();
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean multiplasOrigens = srcs.size() > 1;
        boolean protagonista = f.actorRoleInCandidate() == RoleType.PROTAGONIST;
        boolean afinidadeComprovada = f.favoriteDeclared() || ctx.filmesPositivosAtor(ator) >= 2;
        String papelTexto = protagonista ? "no papel principal" : "no elenco";

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU && temOrigens) {
            v.add(new Variante("act-w1", "elenco",
                    "Conta com " + ator + " " + papelTexto + ", nome que também aparece em " + origens + " no seu diário."));
            v.add(new Variante("act-w2", "pessoa",
                    ator + " é o ponto de conexão com " + origens + ", registrado recentemente por você."));
            return v;
        }

        if (f.favoriteDeclared() && !temOrigens) {
            v.add(new Variante("act-fav0", "pessoa",
                    ator + " está entre os seus atores favoritos e brilha " + papelTexto + " aqui."));
            return v;
        }

        if (f.favoriteDeclared() && protagonista) {
            v.add(new Variante("act-fav1", "pessoa",
                    ator + " lidera o elenco aqui — favorito do seu perfil e presença marcante em " + origens + " no seu diário."));
            v.add(new Variante("act-fav2", "elenco",
                    "Estrelado por " + ator + ", um dos seus nomes favoritos, em um papel que conversa muito bem com " + origens + "."));
            v.add(new Variante("act-fav3", "clima",
                    "Ótima pedida para ver mais de " + ator + " no papel principal depois do destaque em " + origens + "."));
        } else if (afinidadeComprovada && temOrigens) {
            v.add(new Variante("act-af1", "pessoa",
                    ator + " volta a aparecer " + papelTexto + ", presença forte em títulos que você avaliou bem como " + origens + "."));
            v.add(new Variante("act-af2", "elenco",
                    "Destaque para " + ator + " " + papelTexto + ", criando um elo direto com a boa impressão de " + origens + "."));
            v.add(new Variante("act-af3", "clima",
                    "Se você curtiu a entrega de " + ator + " em " + origens + ", este é mais um papel que merece entrar na fila."));
        } else if (sinal == NivelSinal.QUESTIONARIO && temOrigens) {
            v.add(new Variante("act-q1", "pessoa",
                    ator + " conecta este título a " + origens + ", um dos filmes que você marcou ao montar seu perfil."));
            v.add(new Variante("act-q2", "elenco",
                    "Conta com " + ator + " " + papelTexto + ", dividindo o elenco com " + origens + " do seu perfil inicial."));
        } else if (temOrigens) {
            v.add(new Variante("act-b1", "pessoa",
                    ator + " liga este filme a " + origens + ", " + qualificadorOrigem(sinal, multiplasOrigens) + " no seu diário."));
            v.add(new Variante("act-b2", "elenco",
                    "Com " + ator + " " + papelTexto + ", criando uma ponte direta com " + origens + " no seu histórico."));
            v.add(new Variante("act-b3", "clima",
                    "A presença de " + ator + " aproxima esta indicação de " + origens + ", que funcionou bem para você."));
        } else {
            v.add(new Variante("act-raw", "elenco",
                    "Com " + ator + " " + papelTexto + ", nome alinhado ao seu perfil."));
        }
        return v;
    }

    private List<Variante> variantesGenero(ExplanationFactor f1, ExplanationFactor f2, Contexto ctx) {
        String g1 = f1.attribute();
        String g2 = f2 == null ? null : f2.attribute();
        String generoExpr = g2 == null ? expressaoGenero(g1) : expressaoParGeneros(g1, g2);

        List<String> titulosCombinados = titulosLimpos(combinarTitulos(f1.sourceTitles(), f2 == null ? List.of() : f2.sourceTitles()));
        List<Long> idsCombinados = combinarIds(f1.sourceMovieIds(), f2 == null ? List.of() : f2.sourceMovieIds());
        String origens = listarTitulos(titulosCombinados);
        NivelSinal sinal = ctx.sinalMaisForte(idsCombinados);
        boolean multiplasOrigens = titulosCombinados.size() > 1;
        boolean historicoForte = ctx.filmesPositivosGenero(g1) >= 3
                || (g2 != null && ctx.filmesPositivosGenero(g2) >= 3);

        List<Variante> v = new ArrayList<>();
        if (titulosCombinados.isEmpty()) {
            v.add(new Variante("gen-no1", "genero",
                    "Explora " + generoExpr + ", um estilo alinhado às referências do seu perfil."));
            v.add(new Variante("gen-no2", "clima",
                    capitalizar(generoExpr) + " em sintonia com o que costuma funcionar no seu histórico."));
            return v;
        }
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("gen-w1", "genero",
                    "Segue a mesma linha de " + generoExpr + " presente em " + origens + ", registrado no seu diário."));
            v.add(new Variante("gen-w2", "conexao",
                    "Conversa pelo terreno de " + generoExpr + " com " + origens + ", que você assistiu recentemente."));
            return v;
        }

        if (historicoForte) {
            v.add(new Variante("gen-h1", "genero",
                    capitalizar(generoExpr) + " que conversam direto com o que já rendeu ótimas avaliações suas em " + origens + "."));
            v.add(new Variante("gen-h2", "clima",
                    "Mesmo território de " + generoExpr + " que se destacou no seu histórico com títulos como " + origens + "."));
            v.add(new Variante("gen-h3", "voce",
                    "Uma boa pedida para seguir na trilha de " + generoExpr + " aberta por " + origens + " no seu diário."));
        } else if (sinal == NivelSinal.QUESTIONARIO) {
            v.add(new Variante("gen-q1", "genero",
                    "Explora " + generoExpr + ", na mesma linha de " + origens + ", escolhido no seu perfil inicial."));
            v.add(new Variante("gen-q2", "conexao",
                    "Compartilha o clima de " + generoExpr + " com " + origens + ", " + (multiplasOrigens ? "títulos" : "título") + " que você marcou ao começar."));
        } else {
            v.add(new Variante("gen-b1", "genero",
                    "Segue pela linha de " + generoExpr + " de " + origens + ", que você " + verboPositivo(sinal, multiplasOrigens) + " recentemente."));
            v.add(new Variante("gen-b2", "clima",
                    "Se " + origens + " te pegou, vale explorar " + generoExpr + " por este outro ângulo."));
            v.add(new Variante("gen-b3", "conexao",
                    "Dialoga de perto com " + origens + " no mesmo terreno de " + generoExpr + " que funcionou para você."));
        }
        return v;
    }

    private List<Variante> variantesFranquia(ExplanationFactor f, Contexto ctx) {
        String franquia = limparNomeFranquia(f.attribute());
        List<String> srcs = titulosLimpos(f.sourceTitles());
        String origens = listarTitulos(srcs);
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean mesmoNome = srcs.size() == 1
                && normalizar(franquia).equals(normalizar(srcs.get(0)));

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("fra-w1", "franquia",
                    mesmoNome
                            ? "Faz parte do mesmo universo de " + franquia + ", que você registrou no diário."
                            : "Outro capítulo da saga " + franquia + ", da qual você já assistiu a " + origens + "."));
            return v;
        }

        Chronology cron = f.chronology();
        if (mesmoNome || srcs.isEmpty()) {
            v.add(new Variante("fra-m1", "voce",
                    "Depois da sua boa resposta a " + franquia + ", este capítulo expande o mesmo universo com outra história."));
            v.add(new Variante("fra-m2", "franquia",
                    "Faz parte do universo de " + franquia + " — boa pedida para acompanhar mais de perto essa saga."));
            v.add(new Variante("fra-m3", "clima",
                    "Para explorar mais a saga " + franquia + " depois da ótima impressão que o universo deixou no seu diário."));
        } else if (cron == Chronology.BEFORE) {
            v.add(new Variante("fra-b1", "franquia",
                    "Capítulo anterior da saga " + franquia + ", da qual você " + verboReacao(sinal) + " " + origens + "."));
            v.add(new Variante("fra-b2", "capitulo",
                    "Volta ao início do universo " + franquia + " — boa pedida depois do que você aprovou em " + origens + "."));
            v.add(new Variante("fra-b3", "voce",
                    "Apresenta a fase anterior de " + franquia + ", conectando-se diretamente a " + origens + " no seu diário."));
        } else if (cron == Chronology.BETWEEN) {
            v.add(new Variante("fra-i1", "franquia",
                    "Capítulo intermediário da saga " + franquia + ", da qual você " + verboReacao(sinal) + " " + origens + "."));
            v.add(new Variante("fra-i2", "capitulo",
                    "Outro capítulo do universo " + franquia + ", entre as histórias que você já conhece em " + origens + "."));
        } else {
            v.add(new Variante("fra-1", "franquia",
                    "Mais um capítulo da saga " + franquia + ", onde você " + verboReacao(sinal) + " " + origens + " — vale explorar mais desse universo."));
            v.add(new Variante("fra-2", "capitulo",
                    "Expande o universo " + franquia + ", conectando-se diretamente ao que você aprovou em " + origens + "."));
            v.add(new Variante("fra-3", "voce",
                    "Se " + origens + " funcionou bem para você, vale conferir este capítulo dentro da saga " + franquia + "."));
            v.add(new Variante("fra-4", "clima",
                    "Para mergulhar mais fundo em " + franquia + " a partir da boa experiência que você teve com " + origens + "."));
            if (cron == Chronology.AFTER) {
                v.add(new Variante("fra-5", "saga",
                        "Continua o universo de " + franquia + " na sequência direta de " + origens + ", mantendo o mesmo espírito da série."));
            }
        }
        return v;
    }

    private List<Variante> variantesCoLiked(ExplanationFactor f, Contexto ctx) {
        if (!ehCoLikedComReferenciaForte(f)) {
            return variantesVizinhos(f, ctx);
        }
        List<String> srcs = titulosLimpos(f.sourceTitles());
        String origens = listarTitulos(srcs);
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean multiplas = srcs.size() > 1;

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("col-w1", "comunidade",
                    "Costuma aparecer lado a lado com " + origens + " entre pessoas com diários parecidos."));
            v.add(new Variante("col-w2", "descoberta",
                    "Frequentemente conectado a " + origens + " pela comunidade — uma sugestão a partir do seu histórico."));
            return v;
        }

        v.add(new Variante("col-1", "comunidade",
                "Quem curtiu " + origens + " no Nitrate costuma avaliar este filme muito bem."));
        v.add(new Variante("col-2", "descoberta",
                "Muito elogiado por cinéfilos que também aprovaram " + origens + " e compartilham esse tipo de repertório."));
        v.add(new Variante("col-3", "conexao",
                "Aparece com frequência nos diários de quem " + verboPositivo(sinal, multiplas) + " " + origens + "."));
        v.add(new Variante("col-4", "clima",
                "Sugestão conectada a " + origens + " pela forte sintonia com outros perfis parecidos no Nitrate."));
        return v;
    }

    // ==================== JUSTIFICATIVAS COMBINADAS (2 FATORES) ====================

    private List<Variante> variantesCombinadas(ExplanationFactor f1, ExplanationFactor f2, Contexto ctx) {
        if (f1.type() == ConnectionType.GENRE && f2.type() == ConnectionType.GENRE) {
            return variantesGenero(f1, f2, ctx);
        }

        // Normaliza ordem de tipos para reutilizar os padrões combinados
        ExplanationFactor dir = primeiroDoTipo(ConnectionType.DIRECTOR, f1, f2);
        ExplanationFactor act = primeiroDoTipo(ConnectionType.ACTOR, f1, f2);
        ExplanationFactor gen = primeiroDoTipo(ConnectionType.GENRE, f1, f2);
        ExplanationFactor fra = primeiroDoTipo(ConnectionType.FRANCHISE, f1, f2);
        ExplanationFactor col = primeiroDoTipo(ConnectionType.CO_LIKED, f1, f2);
        ExplanationFactor thm = primeiroDoTipo(ConnectionType.KEYWORD_THEME, f1, f2);
        ExplanationFactor viz = primeiroDoTipo(ConnectionType.TASTE_NEIGHBORS, f1, f2);

        List<Long> todosIds = combinarIds(f1.sourceMovieIds(), f2.sourceMovieIds());
        NivelSinal sinal = ctx.sinalMaisForte(todosIds);

        // 1. Diretor + Ator (ex.: Scorsese + De Niro)
        if (dir != null && act != null) {
            String diretor = dir.attribute();
            String ator = act.attribute();
            List<String> dirSrcs = titulosLimpos(dir.sourceTitles());
            List<String> actSrcs = titulosLimpos(act.sourceTitles());
            List<String> comuns = intersecaoTitulos(dirSrcs, actSrcs);
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                String origens = listarTitulos(combinarTitulos(dirSrcs, actSrcs));
                v.add(new Variante("da-w1", "combinacao",
                        "Reúne a direção de " + diretor + " e a atuação de " + ator + ", nomes presentes em " + origens + " no seu diário."));
                return v;
            }
            if (!comuns.isEmpty()) {
                String orig = listarTitulos(comuns);
                String extraAtor = primeiroTituloFora(actSrcs, comuns);
                NivelSinal sinalExtra = sinalDoTitulo(act, extraAtor, ctx);
                boolean curtiuExtra = sinalExtra == NivelSinal.ADOROU || sinalExtra == NivelSinal.AVALIOU_BEM;
                String sufixoExtra = (extraAtor != null && curtiuExtra)
                        ? " — e você também curtiu " + ator + " em " + extraAtor
                        : "";
                v.add(new Variante("da-1", "parceria",
                        comSufixoSeCaber("Retoma a parceria entre " + diretor + " e " + ator + ", dupla que funcionou muito bem para você em " + orig, sufixoExtra)));
                v.add(new Variante("da-2", "pessoa",
                        comSufixoSeCaber(diretor + " e " + ator + " voltam a se encontrar aqui, retomando a sintonia de " + orig, sufixoExtra)));
                v.add(new Variante("da-3", "clima",
                        comSufixoSeCaber("Boa pedida para rever " + ator + " sob o comando de " + diretor + ", depois do impacto de " + orig, sufixoExtra)));
                v.add(new Variante("da-4", "dupla",
                        comSufixoSeCaber("Dupla de peso: " + diretor + " na direção e " + ator + " em cena, como em " + orig, sufixoExtra)));
            } else {
                String d1 = primeiroTitulo(dirSrcs);
                String a1 = primeiroTitulo(actSrcs);
                if (d1 != null && a1 != null) {
                    v.add(new Variante("da-sep1", "cruzamento",
                            "Cruza a direção de " + diretor + " (" + d1 + ") com a presença de " + ator + " (" + a1 + "), unindo dois fios fortes do seu diário."));
                    v.add(new Variante("da-sep2", "pessoa",
                            diretor + " no comando e " + ator + " em cena — uma ponte direta entre o que funcionou em " + d1 + " e " + a1 + "."));
                    v.add(new Variante("da-sep3", "encontro",
                            "Encontro raro de duas referências do seu histórico: a assinatura de " + diretor + " (" + d1 + ") com " + ator + " (" + a1 + ")."));
                    v.add(new Variante("da-sep4", "elenco",
                            "Coloca " + ator + " (de " + a1 + ") sob o olhar autoral de " + diretor + " (de " + d1 + ") em um encontro certeiro."));
                } else if (d1 != null) {
                    v.add(new Variante("da-sep-d1", "pessoa",
                            diretor + " (de " + d1 + ") dirige " + ator + " aqui — juntando duas referências bem alinhadas ao seu gosto."));
                    v.add(new Variante("da-sep-d2", "encontro",
                            "Junta a direção marcante de " + diretor + " em " + d1 + " à presença de " + ator + " no elenco."));
                } else if (a1 != null) {
                    v.add(new Variante("da-sep-a1", "pessoa",
                            ator + " (de " + a1 + ") sob a direção de " + diretor + ", unindo dois nomes com sintonia no seu perfil."));
                } else {
                    v.add(new Variante("da-sep-0", "encontro",
                            "Encontro de " + diretor + " na direção com " + ator + " no elenco — dois nomes alinhados ao seu perfil."));
                }
            }
            return v;
        }

        // 2. Franquia + Diretor ou Ator
        if (fra != null && (dir != null || act != null)) {
            String franquia = limparNomeFranquia(fra.attribute());
            List<String> origList = titulosLimpos(combinarTitulos(fra.sourceTitles(), (dir != null ? dir : act).sourceTitles()));
            String origens = listarTitulos(origList);
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                String detalhe = dir != null ? "com a direção de " + dir.attribute() : "com " + act.attribute() + " no elenco";
                v.add(new Variante("fa-w1", "franquia",
                        "Segue no universo de " + franquia + " " + detalhe + ", ligado a " + origens + " no seu diário."));
                return v;
            }
            if (dir != null) {
                v.add(new Variante("fd-1", "franquia",
                        "Outro capítulo de " + franquia + " com " + dir.attribute() + " de volta à direção, na linha de " + origens + "."));
                v.add(new Variante("fd-2", "pessoa",
                        dir.attribute() + " assume mais uma peça do universo " + franquia + ", conversando direto com " + origens + "."));
                v.add(new Variante("fd-3", "capitulo",
                        "Mantém o elo com o universo de " + franquia + " e traz novamente a assinatura de " + dir.attribute() + " no comando."));
            } else {
                v.add(new Variante("fa-1", "franquia",
                        "Retoma o universo " + franquia + " com " + act.attribute() + " de volta ao elenco, seguindo a trilha de " + origens + "."));
                v.add(new Variante("fa-2", "pessoa",
                        act.attribute() + " retorna ao universo de " + franquia + " depois da boa resposta que você teve em " + origens + "."));
            }
            return v;
        }

        // 3. Diretor + Gênero
        if (dir != null && gen != null) {
            String diretor = dir.attribute();
            String genExpr = expressaoGenero(gen.attribute());
            String origDir = primeiroTitulo(titulosLimpos(dir.sourceTitles()));
            String origens = listarTitulos(titulosLimpos(combinarTitulos(dir.sourceTitles(), gen.sourceTitles())));
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                v.add(new Variante("dg-w1", "direcao",
                        "Combina a direção de " + diretor + " com " + genExpr + ", pontos em comum com " + origens + " no seu diário."));
                return v;
            }
            String ancora = origDir != null ? origDir : origens;
            v.add(new Variante("dg-1", "pessoa",
                    diretor + " volta ao terreno de " + genExpr + ", combinação autoral que já funcionou muito bem para você em " + ancora + "."));
            v.add(new Variante("dg-2", "clima",
                    "Na mesma pegada de " + ancora + ", com " + diretor + " no comando de " + genExpr + " cheio de tensão e estilo."));
            v.add(new Variante("dg-3", "direcao",
                    "O olhar marcante de " + diretor + " sobre " + genExpr + " — um caminho bem alinhado ao que você curtiu em " + ancora + "."));
            v.add(new Variante("dg-4", "genero",
                    capitalizar(genExpr) + " com a assinatura visual de " + diretor + ", ecoando o clima que se destacou em " + ancora + "."));
            return v;
        }

        // 4. Ator + Gênero
        if (act != null && gen != null) {
            String ator = act.attribute();
            String genExpr = expressaoGenero(gen.attribute());
            String origAct = primeiroTitulo(titulosLimpos(act.sourceTitles()));
            String origens = listarTitulos(titulosLimpos(combinarTitulos(act.sourceTitles(), gen.sourceTitles())));
            String ancora = origAct != null ? origAct : origens;
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                v.add(new Variante("ag-w1", "elenco",
                        "Junta " + ator + " a " + genExpr + ", elementos presentes em " + origens + " no seu diário."));
                return v;
            }
            v.add(new Variante("ag-1", "pessoa",
                    ator + " de volta ao terreno de " + genExpr + ", ecoando a energia que funcionou bem para você em " + ancora + "."));
            v.add(new Variante("ag-2", "genero",
                    capitalizar(genExpr) + " com " + ator + " no elenco — um encontro bem próximo do que você aprovou em " + ancora + "."));
            v.add(new Variante("ag-3", "clima",
                    "Se você curtiu " + ator + " em " + ancora + ", vale conferir outra passagem marcante por " + genExpr + "."));
            return v;
        }

        // 5. Diretor / Ator / Gênero + CO_LIKED
        if (col != null) {
            boolean refForte = ehCoLikedComReferenciaForte(col);
            String origCol = refForte ? listarTitulos(titulosLimpos(col.sourceTitles())) : null;
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU && refForte) {
                v.add(new Variante("cl-w1", "comunidade",
                        "Além de compartilhar elementos com " + origCol + ", costuma aparecer associado a esse filme na comunidade."));
                return v;
            }
            if (dir != null) {
                String origDir = primeiroTitulo(titulosLimpos(dir.sourceTitles()));
                if (refForte) {
                    v.add(new Variante("dc-1", "pessoa",
                            dir.attribute() + " assina a direção aqui — e o filme costuma conquistar quem curtiu " + origCol + "."));
                    v.add(new Variante("dc-2", "comunidade",
                            "Muito elogiado por quem gostou de " + origCol + (origDir != null ? ", com " + dir.attribute() + " (" + origDir + ") no comando." : ", sob a direção de " + dir.attribute() + ".")));
                } else {
                    v.add(new Variante("dc-1", "pessoa",
                            dir.attribute() + " assina a direção" + (origDir != null ? " (como em " + origDir + ")" : "") + " e o filme é bem avaliado por perfis parecidos com o seu."));
                }
            } else if (act != null) {
                String origAct = primeiroTitulo(titulosLimpos(act.sourceTitles()));
                if (refForte) {
                    v.add(new Variante("ac-1", "pessoa",
                            act.attribute() + " no elenco e forte aprovação de quem também curtiu " + origCol + "."));
                    v.add(new Variante("ac-2", "comunidade",
                            "Muito bem avaliado por quem aprovou " + origCol + ", com " + act.attribute() + " em cena."));
                } else {
                    v.add(new Variante("ac-1", "pessoa",
                            act.attribute() + " no elenco" + (origAct != null ? " (como em " + origAct + ")" : "") + " e boa recepção entre pessoas com gosto parecido no Nitrate."));
                }
            } else if (gen != null) {
                String genExpr = expressaoGenero(gen.attribute());
                if (refForte) {
                    v.add(new Variante("gc-1", "comunidade",
                            "Costuma conquistar quem curtiu " + origCol + " e caminha pelo terreno de " + genExpr + "."));
                    v.add(new Variante("gc-2", "genero",
                            capitalizar(genExpr) + " muito bem recebidos por quem também aprovou " + origCol + "."));
                } else {
                    v.add(new Variante("gc-1", "comunidade",
                            "Muito bem avaliado por pessoas com gosto parecido no Nitrate, na linha de " + genExpr + "."));
                }
            }
            if (!v.isEmpty()) return v;
        }

        // 6. Tema/Keyword + Diretor / Ator / CO_LIKED (com rastreabilidade estrita de sourceTitles e abertura gramatical)
        if (thm != null && thm.attribute() != null) {
            String tema = thm.attribute();
            boolean podeAbrir = KeywordTranslator.canOpenSentence(tema);
            List<String> thmSrcs = titulosLimpos(thm.sourceTitles());
            List<Variante> v = new ArrayList<>();
            if (dir != null) {
                List<String> dirSrcs = titulosLimpos(dir.sourceTitles());
                List<String> comuns = intersecaoTitulos(dirSrcs, thmSrcs);
                String dirRef = primeiroTitulo(dirSrcs);
                String comumRef = primeiroTitulo(comuns);
                if (comumRef != null) {
                    // O filme citado realmente compartilha TANTO o diretor QUANTO o tema
                    v.add(new Variante("dt-1", "pessoa",
                            dir.attribute() + " volta a explorar " + tema + ", combinação que funcionou muito bem para você em " + comumRef + "."));
                    if (podeAbrir) {
                        v.add(new Variante("dt-2", "atmosfera",
                                capitalizar(tema) + " sob a direção de " + dir.attribute() + ", dialogando com o que chamou sua atenção em " + comumRef + "."));
                    }
                    v.add(new Variante("dt-3", "direcao",
                            "A assinatura de " + dir.attribute() + " aplicada a " + tema + ", na mesma linha do que se destacou em " + comumRef + "."));
                    v.add(new Variante("dt-4", "clima",
                            "Se " + comumRef + " te prendeu, vale conferir " + dir.attribute() + " explorando " + tema + " novamente."));
                } else if (dirRef != null) {
                    // O filme citado é do diretor, mas o tema veio de outro filme: não atribuir o tema a dirRef
                    v.add(new Variante("dt-sep1", "pessoa",
                            dir.attribute() + " volta à direção em uma história sobre " + tema + " — o mesmo cineasta de " + dirRef + "."));
                    v.add(new Variante("dt-sep2", "direcao",
                            "Dirigido por " + dir.attribute() + " (de " + dirRef + "), agora explorando " + tema + "."));
                    v.add(new Variante("dt-sep3", "clima",
                            "Mesma direção de " + dir.attribute() + " que você viu em " + dirRef + ", aqui voltada a " + tema + "."));
                } else {
                    v.add(new Variante("dt-0", "pessoa",
                            dir.attribute() + " na direção em uma história sobre " + tema + ", alinhada ao seu perfil."));
                }
                return v;
            }
            if (col != null) {
                boolean refForte = ehCoLikedComReferenciaForte(col);
                if (refForte) {
                    String origCol = listarTitulos(titulosLimpos(col.sourceTitles()));
                    if (podeAbrir) {
                        v.add(new Variante("ct-1", "descoberta",
                                capitalizar(tema) + " com boa aprovação entre cinéfilos que também curtiram " + origCol + " no Nitrate."));
                    }
                    v.add(new Variante("ct-2", "comunidade",
                            "Muito bem avaliado por quem gostou de " + origCol + ", explorando " + tema + "."));
                } else {
                    // Suporte baixo em CO_LIKED: não citar um filme âncora único como relação direta
                    v.add(new Variante("ct-c1", "comunidade",
                            "Muito bem avaliado por pessoas com gosto parecido no Nitrate, em uma história sobre " + tema + "."));
                    v.add(new Variante("ct-c2", "descoberta",
                            "Descoberta entre perfis com histórico semelhante ao seu, explorando " + tema + "."));
                }
                return v;
            }
            if (act != null) {
                List<String> actSrcs = titulosLimpos(act.sourceTitles());
                List<String> comuns = intersecaoTitulos(actSrcs, thmSrcs);
                String actRef = primeiroTitulo(actSrcs);
                String comumRef = primeiroTitulo(comuns);
                if (comumRef != null) {
                    // Só cita o filme como compartilhando ator + tema quando ele está em AMBOS os sourceTitles
                    v.add(new Variante("at-1", "pessoa",
                            act.attribute() + " em uma história sobre " + tema + ", próxima do que funcionou em " + comumRef + "."));
                    if (podeAbrir) {
                        v.add(new Variante("at-2", "atmosfera",
                                capitalizar(tema) + " com " + act.attribute() + " no elenco, no clima de " + comumRef + "."));
                    }
                    v.add(new Variante("at-3", "elenco",
                            "Coloca " + act.attribute() + " no centro de uma trama sobre " + tema + ", como em " + comumRef + "."));
                } else if (actRef != null) {
                    // Nunca mistura filmes exclusivos do ator com o tema (evita atribuir crime organizado a Coringa)
                    String thmRef = primeiroTitulo(thmSrcs);
                    v.add(new Variante("at-sep1", "pessoa",
                            act.attribute() + " (de " + actRef + ") em uma história sobre " + tema
                                    + (thmRef != null ? ", tema presente em " + thmRef + "." : ".")));
                    v.add(new Variante("at-sep2", "elenco",
                            "Com " + act.attribute() + " no elenco — também em " + actRef + " — em uma trama voltada a " + tema + "."));
                } else {
                    v.add(new Variante("at-0", "elenco",
                            act.attribute() + " em uma trama sobre " + tema + ", alinhada ao seu perfil."));
                }
                return v;
            }
        }

        // 7. Vizinhos de gosto + Diretor / Ator / Gênero / Tema
        if (viz != null) {
            List<Variante> v = new ArrayList<>();
            if (dir != null) {
                v.add(new Variante("vd-1", "pessoa",
                        dir.attribute() + " na direção e destaque entre pessoas no Nitrate com gosto parecido com o seu."));
                v.add(new Variante("vd-2", "comunidade",
                        "Muito bem avaliado por cinéfilos de gosto próximo ao seu, com assinatura de " + dir.attribute() + "."));
                return v;
            }
            if (gen != null) {
                v.add(new Variante("vg-1", "comunidade",
                        "Forte sintonia com perfis parecidos com o seu no terreno de " + expressaoGenero(gen.attribute()) + "."));
                return v;
            }
        }

        return variantesSimples(f1, ctx);
    }

    private List<Variante> variantesComQuestionario(ExplanationFactor principal, String motivoQuiz, Contexto ctx) {
        NivelSinal sinal = ctx.sinalMaisForte(principal.sourceMovieIds());
        List<String> srcs = titulosLimpos(principal.sourceTitles());
        boolean temOrigens = !srcs.isEmpty();
        String origens = listarTitulos(srcs);
        List<Variante> v = new ArrayList<>();

        if (principal.type() == ConnectionType.DIRECTOR) {
            if (temOrigens) {
                v.add(new Variante("qd-1", "perfil",
                        "Conversa com sua preferência por " + motivoQuiz + " e ainda traz a direção de " + principal.attribute() + ", como em " + origens + "."));
            }
            v.add(new Variante("qd-2", "combinacao",
                    "Une o estilo de " + motivoQuiz + " que você marcou no perfil à direção de " + principal.attribute() + "."));
            return v;
        }
        if (principal.type() == ConnectionType.ACTOR) {
            if (temOrigens) {
                v.add(new Variante("qa-1", "perfil",
                        "Alinhado ao seu gosto por " + motivoQuiz + " e conectado a " + origens + " pela presença de " + principal.attribute() + "."));
                v.add(new Variante("qa-2", "combinacao",
                        "Combina seu interesse por " + motivoQuiz + " com " + principal.attribute() + " no elenco, como em " + origens + "."));
            } else {
                v.add(new Variante("qa-0", "combinacao",
                        "Combina seu interesse por " + motivoQuiz + " com " + principal.attribute() + " no elenco."));
            }
            return v;
        }
        if (principal.type() == ConnectionType.CO_LIKED && sinal != NivelSinal.ASSISTIU) {
            if (ehCoLikedComReferenciaForte(principal)) {
                v.add(new Variante("qc-1", "perfil",
                        "Combina com sua preferência por " + motivoQuiz + " e costuma agradar quem também curtiu " + origens + "."));
            } else {
                v.add(new Variante("qc-c1", "perfil",
                        "Combina com sua preferência por " + motivoQuiz + " e é bem avaliado por perfis com gosto parecido com o seu."));
            }
            return v;
        }
        // Para GENRE, evita duplicar o mesmo gênero do questionário e do grafo
        if (principal.type() == ConnectionType.GENRE
                && !normalizar(motivoQuiz).contains(normalizar(principal.attribute()))) {
            if (temOrigens) {
                v.add(new Variante("qg-1", "perfil",
                        "Alinhado ao que você marcou sobre " + motivoQuiz + " e próximo de " + origens + " no seu histórico."));
            } else {
                v.add(new Variante("qg-0", "perfil",
                        "Alinhado ao que você marcou sobre " + motivoQuiz + " e voltado a " + expressaoGenero(principal.attribute()) + "."));
            }
            return v;
        }
        return variantesSimples(principal, ctx);
    }

    // ==================== SELEÇÃO DETERMINÍSTICA COM VARIAÇÃO ====================

    private String escolherVariante(List<Variante> opcoes,
                                    Long movieId,
                                    int indice,
                                    Deque<String> templatesRecentes,
                                    Deque<String> aberturasRecentes,
                                    Set<String> iniciosUsados) {
        List<Variante> candidatas = opcoes;
        if (opcoes.size() > 1) {
            List<Variante> curtas = new ArrayList<>(opcoes.size());
            for (Variante v : opcoes) {
                if (v.texto().length() <= MAX_TAMANHO_FRASE) curtas.add(v);
            }
            if (!curtas.isEmpty()) candidatas = curtas;
        }
        if (candidatas.size() == 1) {
            registrarUso(candidatas.get(0), templatesRecentes, aberturasRecentes, iniciosUsados);
            return candidatas.get(0).texto();
        }
        int base = Math.floorMod(Objects.hashCode(movieId) * 31 + indice * 17, candidatas.size());

        // 1ª tentativa: evita template repetido, mesma abertura recente E mesmo início textual no lote inteiro
        for (int passo = 0; passo < candidatas.size(); passo++) {
            Variante cand = candidatas.get((base + passo) % candidatas.size());
            String inicio = chaveInicio(cand.texto());
            boolean inicioRepetido = iniciosUsados != null && inicio != null && iniciosUsados.contains(inicio);
            if (!templatesRecentes.contains(cand.id()) && !aberturasRecentes.contains(cand.abertura()) && !inicioRepetido) {
                registrarUso(cand, templatesRecentes, aberturasRecentes, iniciosUsados);
                return cand.texto();
            }
        }
        // 2ª tentativa: evita template repetido e abertura recente
        for (int passo = 0; passo < candidatas.size(); passo++) {
            Variante cand = candidatas.get((base + passo) % candidatas.size());
            if (!templatesRecentes.contains(cand.id()) && !aberturasRecentes.contains(cand.abertura())) {
                registrarUso(cand, templatesRecentes, aberturasRecentes, iniciosUsados);
                return cand.texto();
            }
        }
        // 3ª tentativa: evita ao menos repetir o mesmo template no lote
        for (int passo = 0; passo < candidatas.size(); passo++) {
            Variante cand = candidatas.get((base + passo) % candidatas.size());
            if (!templatesRecentes.contains(cand.id())) {
                registrarUso(cand, templatesRecentes, aberturasRecentes, iniciosUsados);
                return cand.texto();
            }
        }
        // 4ª tentativa: escolhe o template menos recentemente usado
        Variante menosRecente = candidatas.get(base);
        int piorRecencia = Integer.MAX_VALUE;
        List<String> ordemUso = new ArrayList<>(templatesRecentes);
        for (int passo = 0; passo < candidatas.size(); passo++) {
            Variante cand = candidatas.get((base + passo) % candidatas.size());
            int pos = ordemUso.lastIndexOf(cand.id());
            if (pos < piorRecencia) {
                piorRecencia = pos;
                menosRecente = cand;
            }
        }
        registrarUso(menosRecente, templatesRecentes, aberturasRecentes, iniciosUsados);
        return menosRecente.texto();
    }

    private static void registrarUso(Variante escolhida, Deque<String> templates, Deque<String> aberturas,
                                     Set<String> iniciosUsados) {
        templates.addLast(escolhida.id());
        while (templates.size() > JANELA_TEMPLATES) templates.removeFirst();
        aberturas.addLast(escolhida.abertura());
        while (aberturas.size() > JANELA_ABERTURAS) aberturas.removeFirst();
        if (iniciosUsados != null) {
            String inicio = chaveInicio(escolhida.texto());
            if (inicio != null) iniciosUsados.add(inicio);
        }
    }

    /** Chave da abertura (primeira palavra estrutural, ex.: "traz", "expande", "se", "mais") para evitar inícios repetidos no lote. */
    private static String chaveInicio(String texto) {
        if (texto == null || texto.isBlank()) return null;
        String[] p = texto.trim().split("\\s+");
        if (p.length == 0) return null;
        String w1 = normalizar(p[0].replaceAll("[^\\p{L}\\p{N}]", ""));
        if (p.length >= 2 && (w1.equals("o") || w1.equals("a") || w1.equals("um") || w1.equals("uma") || w1.equals("na") || w1.equals("no"))) {
            String w2 = normalizar(p[1].replaceAll("[^\\p{L}\\p{N}]", ""));
            return w1 + " " + w2;
        }
        return w1;
    }

    // ==================== AUXILIARES LINGUÍSTICOS ====================

    private static String verboPositivo(NivelSinal sinal, boolean plural) {
        return switch (sinal) {
            case ADOROU -> "avaliou muito bem";
            case AVALIOU_BEM -> "avaliou positivamente";
            case QUESTIONARIO -> "marcou no perfil";
            case ASSISTIU -> plural ? "registrou" : "registrou";
        };
    }

    private static String verboReacao(NivelSinal sinal) {
        return switch (sinal) {
            case ADOROU -> "avaliou muito bem";
            case AVALIOU_BEM -> "curtiu";
            case QUESTIONARIO -> "demonstrou interesse por";
            case ASSISTIU -> "assistiu a";
        };
    }

    private static String qualificadorOrigem(NivelSinal sinal, boolean plural) {
        return switch (sinal) {
            case ADOROU -> plural ? "filmes que você avaliou muito bem" : "um filme que você avaliou muito bem";
            case AVALIOU_BEM -> plural ? "filmes que você avaliou positivamente" : "um filme que você avaliou positivamente";
            case QUESTIONARIO -> plural ? "títulos do seu perfil inicial" : "um título do seu perfil inicial";
            case ASSISTIU -> plural ? "títulos presentes no seu diário" : "um título presente no seu diário";
        };
    }

    private static String expressaoGenero(String nome) {
        if (nome == null || nome.isBlank()) return "esse gênero";
        String lower = nome.trim().toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "documentário" -> "documentários";
            case "família" -> "filmes para a família";
            case "cinema tv" -> "cinema de TV";
            default -> "filmes de " + lower;
        };
    }

    private static String expressaoParGeneros(String g1, String g2) {
        String l1 = g1.trim().toLowerCase(Locale.ROOT);
        String l2 = g2.trim().toLowerCase(Locale.ROOT);
        if (l1.equals("documentário") || l2.equals("documentário")) {
            return expressaoGenero(g1) + " e " + expressaoGenero(g2);
        }
        return "histórias de " + l1 + " e " + l2;
    }

    private static List<String> titulosLimpos(List<String> titulos) {
        if (titulos == null || titulos.isEmpty()) return List.of();
        Set<String> vistos = new HashSet<>();
        List<String> out = new ArrayList<>();
        for (String t : titulos) {
            if (t == null || t.isBlank()) continue;
            String limpo = t.trim();
            if (vistos.add(normalizar(limpo))) {
                out.add(limpo);
            }
        }
        return out;
    }

    private static String primeiroTitulo(List<String> titulos) {
        return (titulos == null || titulos.isEmpty()) ? null : titulos.get(0);
    }

    private static String primeiroTituloFora(List<String> titulos, List<String> excluir) {
        if (titulos == null || titulos.isEmpty()) return null;
        for (String t : titulos) {
            if (excluir == null || !excluir.contains(t)) return t;
        }
        return null;
    }

    private static NivelSinal sinalDoTitulo(ExplanationFactor f, String titulo, Contexto ctx) {
        if (f == null || titulo == null || f.sourceMovieIds() == null || f.sourceTitles() == null) {
            return NivelSinal.AVALIOU_BEM;
        }
        String alvo = normalizar(titulo);
        int limit = Math.min(f.sourceMovieIds().size(), f.sourceTitles().size());
        for (int i = 0; i < limit; i++) {
            String t = f.sourceTitles().get(i);
            if (t != null && normalizar(t).equals(alvo)) {
                return ctx.sinalMaisForte(List.of(f.sourceMovieIds().get(i)));
            }
        }
        return NivelSinal.AVALIOU_BEM;
    }

    private static String comSufixoSeCaber(String base, String sufixo) {
        if (sufixo == null || sufixo.isEmpty()) return base + ".";
        return (base.length() + sufixo.length() + 1 <= MAX_TAMANHO_FRASE)
                ? base + sufixo + "."
                : base + ".";
    }

    private static String listarTitulos(List<String> titulos) {
        List<String> limpos = titulosLimpos(titulos);
        if (limpos.isEmpty()) return "seu histórico";
        if (limpos.size() == 1) return limpos.get(0);
        return limpos.get(0) + " e " + limpos.get(1);
    }

    private static ExplanationFactor primeiroDoTipo(ConnectionType tipo, ExplanationFactor f1, ExplanationFactor f2) {
        if (f1.type() == tipo) return f1;
        if (f2.type() == tipo) return f2;
        return null;
    }

    private static List<String> combinarTitulos(List<String> a, List<String> b) {
        List<String> res = new ArrayList<>(a);
        for (String t : b) {
            if (!res.contains(t)) res.add(t);
        }
        return res;
    }

    private static List<Long> combinarIds(List<Long> a, List<Long> b) {
        List<Long> res = new ArrayList<>(a);
        for (Long id : b) {
            if (!res.contains(id)) res.add(id);
        }
        return res;
    }

    private static List<String> intersecaoTitulos(List<String> a, List<String> b) {
        List<String> res = new ArrayList<>();
        for (String t : a) {
            if (b.contains(t)) res.add(t);
        }
        return res;
    }

    private static String limparNomeFranquia(String nome) {
        if (nome == null) return "";
        return nome.replaceAll("(?i)\\s*(:\\s*cole[cç][aã]o|-\\s*cole[cç][aã]o|\\(cole[cç][aã]o\\)|\\bcole[cç][aã]o|\\bcollection)\\s*$", "").trim();
    }

    private static String normalizar(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static String capitalizar(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
