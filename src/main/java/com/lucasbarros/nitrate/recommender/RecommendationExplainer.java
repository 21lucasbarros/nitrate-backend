package com.lucasbarros.nitrate.recommender;

import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.RoleType;
import com.lucasbarros.nitrate.graph.ConnectionType;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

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
    private static final int JANELA_TEMPLATES = 4;
    private static final int JANELA_ABERTURAS = 2;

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
            Map<Long, String> motivoQuestionarioPorFilme
    ) {
        public static final Contexto VAZIO = new Contexto(Map.of(), PersonAffinityProfile.VAZIO, Map.of());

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
        List<RecommendationResult> explicados = new ArrayList<>(resultados.size());

        for (int i = 0; i < resultados.size(); i++) {
            RecommendationResult r = resultados.get(i);
            String texto = explicarItem(r, ctx, i, templatesRecentes, aberturasRecentes);
            explicados.add(r.withExplanation(texto));
        }
        return explicados;
    }

    /** Gera explicações variadas para sugestões vindas diretamente do questionário (sem diário). */
    public String explicarQuestionario(List<String> motivosQuestionario, Long movieId, int indice,
                                       Deque<String> templatesRecentes, Deque<String> aberturasRecentes) {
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
        return escolherVariante(opcoes, movieId, indice, templatesRecentes, aberturasRecentes);
    }

    private String explicarItem(RecommendationResult resultado,
                                Contexto ctx,
                                int indice,
                                Deque<String> templatesRecentes,
                                Deque<String> aberturasRecentes) {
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
                return explicarQuestionario(List.of(motivoQuiz), movieId, indice, templatesRecentes, aberturasRecentes);
            }
            if (resultado.getReasons() != null && !resultado.getReasons().isEmpty()) {
                return capitalizar(resultado.getReasons().get(0)) + ".";
            }
            return "Sugerido a partir das relações do seu histórico no Nitrate.";
        }

        ExplanationFactor principal = fatores.get(0);
        ExplanationFactor secundario = selecionarFatorSecundario(fatores, principal);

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

        return escolherVariante(variantes, movieId, indice, templatesRecentes, aberturasRecentes);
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
        };
    }

    private List<Variante> variantesDiretor(ExplanationFactor f, Contexto ctx) {
        String diretor = f.attribute();
        String origens = listarTitulos(f.sourceTitles());
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean multiplasOrigens = f.sourceTitles().size() > 1;
        boolean afinidadeComprovada = f.favoriteDeclared() || ctx.perfil().filmesPositivosDiretor(diretor) >= 2;

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("dir-w1", "direcao",
                    "Também dirigido por " + diretor + ", o mesmo nome por trás de " + origens + ", que está no seu diário."));
            v.add(new Variante("dir-w2", "pessoa",
                    diretor + " assina a direção aqui e em " + origens + ", título que você registrou recentemente."));
            return v;
        }

        if (f.favoriteDeclared()) {
            v.add(new Variante("dir-fav1", "pessoa",
                    diretor + " está entre seus diretores favoritos, e sua boa resposta a " + origens + " reforça essa indicação."));
            v.add(new Variante("dir-fav2", "conexao",
                    "Mais um trabalho de " + diretor + ", um dos seus diretores favoritos — na mesma trilha de " + origens + "."));
            v.add(new Variante("dir-fav3", "voce",
                    "Você colocou " + diretor + " nos favoritos e " + verboPositivo(sinal, multiplasOrigens) + " " + origens + ". Boa chance de revisitar o estilo do diretor."));
        } else if (afinidadeComprovada) {
            v.add(new Variante("dir-af1", "voce",
                    "Você tem respondido muito bem ao cinema de " + diretor + ", como em " + origens + ". Uma ótima chance de explorar mais da filmografia."));
            v.add(new Variante("dir-af2", "direcao",
                    "Dirigido por " + diretor + ", nome que já rendeu boas avaliações no seu diário em " + origens + "."));
            v.add(new Variante("dir-af3", "conexao",
                    "Traz novamente a direção de " + diretor + ", um padrão positivo recorrente no seu histórico a partir de " + origens + "."));
        } else if (sinal == NivelSinal.ADOROU) {
            v.add(new Variante("dir-1a", "voce",
                    "Você avaliou muito bem " + origens + ", de " + diretor + " — uma boa oportunidade para conhecer outro trabalho do diretor."));
            v.add(new Variante("dir-1b", "direcao",
                    "Assinado por " + diretor + ", o mesmo diretor de " + origens + ", que se destacou nas suas avaliações."));
            v.add(new Variante("dir-1c", "conexao",
                    "Depois da ótima impressão deixada por " + origens + ", vale conferir outra obra dirigida por " + diretor + "."));
            v.add(new Variante("dir-1d", "pessoa",
                    diretor + " também está por trás de " + origens + ", um dos filmes mais bem avaliados do seu diário."));
        } else if (sinal == NivelSinal.QUESTIONARIO) {
            v.add(new Variante("dir-q1", "direcao",
                    "Compartilha a direção de " + diretor + " com " + origens + ", filme que você marcou no seu perfil de gostos."));
            v.add(new Variante("dir-q2", "conexao",
                    "Mais um título dirigido por " + diretor + ", conectando-se diretamente a " + origens + ", escolhido no seu questionário."));
        } else {
            v.add(new Variante("dir-b1", "direcao",
                    "Traz a mesma direção de " + diretor + " presente em " + origens + ", que você avaliou positivamente."));
            v.add(new Variante("dir-b2", "pessoa",
                    diretor + " volta à direção aqui, criando uma ponte direta com " + origens + " no seu histórico."));
            v.add(new Variante("dir-b3", "conexao",
                    "Sugestão ligada a " + origens + " pela direção de " + diretor + ", que já funcionou bem no seu diário."));
        }
        return v;
    }

    private List<Variante> variantesAtor(ExplanationFactor f, Contexto ctx) {
        String ator = f.attribute();
        String origens = listarTitulos(f.sourceTitles());
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean multiplasOrigens = f.sourceTitles().size() > 1;
        boolean protagonista = f.actorRoleInCandidate() == RoleType.PROTAGONIST;
        boolean afinidadeComprovada = f.favoriteDeclared() || ctx.perfil().filmesPositivosAtor(ator) >= 2;
        String papelTexto = protagonista ? "no elenco principal" : "no elenco";

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("act-w1", "elenco",
                    "Conta com " + ator + " " + papelTexto + ", nome que também aparece em " + origens + " no seu diário."));
            v.add(new Variante("act-w2", "pessoa",
                    ator + " é o ponto de conexão com " + origens + ", registrado recentemente por você."));
            return v;
        }

        if (f.favoriteDeclared() && protagonista) {
            v.add(new Variante("act-fav1", "pessoa",
                    ator + " está entre seus favoritos e lidera o elenco, seguindo a linha de " + origens + ", que você " + verboPositivo(sinal, multiplasOrigens) + "."));
            v.add(new Variante("act-fav2", "elenco",
                    "Traz " + ator + " — um dos seus nomes favoritos — no papel principal, conversando com " + origens + "."));
            v.add(new Variante("act-fav3", "conexao",
                    "Ponte direta com " + origens + " por meio de " + ator + ", que você marcou entre seus atores favoritos."));
        } else if (afinidadeComprovada) {
            v.add(new Variante("act-af1", "elenco",
                    "Traz " + ator + " " + papelTexto + ", presença recorrente entre os filmes que você avaliou bem, como " + origens + "."));
            v.add(new Variante("act-af2", "pessoa",
                    ator + " volta a aparecer aqui " + papelTexto + " — um elo forte com " + origens + " no seu histórico."));
            v.add(new Variante("act-af3", "conexao",
                    "Conecta-se a " + origens + " através de " + ator + ", nome que tem rendido boas experiências no seu diário."));
        } else if (sinal == NivelSinal.QUESTIONARIO) {
            v.add(new Variante("act-q1", "pessoa",
                    ator + " conecta esta recomendação a " + origens + ", título que você indicou no perfil inicial."));
            v.add(new Variante("act-q2", "elenco",
                    "Conta com " + ator + " " + papelTexto + ", compartilhando elenco com " + origens + "."));
        } else {
            v.add(new Variante("act-b1", "pessoa",
                    ator + " está entre os elementos que conectam este filme a " + origens + ", " + qualificadorOrigem(sinal, multiplasOrigens) + "."));
            v.add(new Variante("act-b2", "elenco",
                    "Conta com " + ator + " " + papelTexto + ", criando uma ligação direta com " + origens + "."));
            v.add(new Variante("act-b3", "conexao",
                    "A presença de " + ator + " aproxima esta indicação de " + origens + ", que você " + verboPositivo(sinal, multiplasOrigens) + "."));
        }
        return v;
    }

    private List<Variante> variantesGenero(ExplanationFactor f1, ExplanationFactor f2, Contexto ctx) {
        String g1 = f1.attribute();
        String g2 = f2 == null ? null : f2.attribute();
        String generoExpr = g2 == null ? expressaoGenero(g1) : expressaoParGeneros(g1, g2);

        List<String> titulosCombinados = combinarTitulos(f1.sourceTitles(), f2 == null ? List.of() : f2.sourceTitles());
        List<Long> idsCombinados = combinarIds(f1.sourceMovieIds(), f2 == null ? List.of() : f2.sourceMovieIds());
        String origens = listarTitulos(titulosCombinados);
        NivelSinal sinal = ctx.sinalMaisForte(idsCombinados);
        boolean multiplasOrigens = titulosCombinados.size() > 1;
        boolean historicoForte = ctx.perfil().filmesPositivosGenero(g1) >= 3
                || (g2 != null && ctx.perfil().filmesPositivosGenero(g2) >= 3);

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("gen-w1", "genero",
                    "Segue a mesma linha de " + generoExpr + " presente em " + origens + ", registrado no seu diário."));
            v.add(new Variante("gen-w2", "conexao",
                    "Conversa pelo terreno de " + generoExpr + " com " + origens + ", que você assistiu recentemente."));
            return v;
        }

        if (historicoForte) {
            v.add(new Variante("gen-h1", "historico",
                    "Seu histórico mostra boa receptividade a " + generoExpr + ", presente em filmes como " + origens + "."));
            v.add(new Variante("gen-h2", "genero",
                    "Caminha pelo território de " + generoExpr + " que tem funcionado bem no seu diário, como em " + origens + "."));
            v.add(new Variante("gen-h3", "conexao",
                    "Aproxima-se de " + origens + " pela afinidade do seu perfil com " + generoExpr + "."));
        } else if (sinal == NivelSinal.QUESTIONARIO) {
            v.add(new Variante("gen-q1", "genero",
                    "Explora " + generoExpr + ", na mesma linha de " + origens + ", escolhido no seu perfil inicial."));
            v.add(new Variante("gen-q2", "conexao",
                    "Compartilha o universo de " + generoExpr + " com " + origens + ", que você marcou ao começar."));
        } else {
            v.add(new Variante("gen-b1", "genero",
                    "Segue o terreno de " + generoExpr + " presente em " + origens + ", que você " + verboPositivo(sinal, multiplasOrigens) + "."));
            v.add(new Variante("gen-b2", "conexao",
                    "Conversa com " + origens + " por explorar " + generoExpr + ", algo que teve boa recepção recente sua."));
            v.add(new Variante("gen-b3", "voce",
                    "Se " + origens + " funcionou bem para você, esta sugestão segue pelo mesmo terreno de " + generoExpr + "."));
        }
        return v;
    }

    private List<Variante> variantesFranquia(ExplanationFactor f, Contexto ctx) {
        String franquia = f.attribute();
        String origens = listarTitulos(f.sourceTitles());
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean mesmoNome = f.sourceTitles().size() == 1
                && normalizar(franquia).equals(normalizar(f.sourceTitles().get(0)));

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("fra-w1", "franquia",
                    mesmoNome
                            ? "Faz parte do mesmo universo de " + franquia + ", que você registrou no diário."
                            : "Expande a franquia " + franquia + ", da qual você já assistiu a " + origens + "."));
            return v;
        }

        if (mesmoNome) {
            v.add(new Variante("fra-m1", "voce",
                    "Você " + verboReacao(sinal) + " " + franquia + " — esta produção expande o mesmo universo com uma nova história."));
            v.add(new Variante("fra-m2", "franquia",
                    "Continua explorando o universo de " + franquia + ", que já rendeu uma ótima resposta no seu histórico."));
            v.add(new Variante("fra-m3", "conexao",
                    "Para seguir imerso na saga " + franquia + " depois da boa experiência que você teve com a série."));
        } else {
            v.add(new Variante("fra-1", "franquia",
                    "Expande a franquia " + franquia + ", da qual você " + verboReacao(sinal) + " " + origens + "."));
            v.add(new Variante("fra-2", "voce",
                    "Você já demonstrou boa receptividade ao universo de " + franquia + " em " + origens + ". Mais um capítulo da mesma saga."));
            v.add(new Variante("fra-3", "conexao",
                    "Dá continuidade ao universo de " + franquia + ", conectando-se diretamente a " + origens + " no seu diário."));
        }
        return v;
    }

    private List<Variante> variantesCoLiked(ExplanationFactor f, Contexto ctx) {
        String origens = listarTitulos(f.sourceTitles());
        NivelSinal sinal = ctx.sinalMaisForte(f.sourceMovieIds());
        boolean multiplas = f.sourceTitles().size() > 1;

        List<Variante> v = new ArrayList<>();
        if (sinal == NivelSinal.ASSISTIU) {
            v.add(new Variante("col-w1", "comunidade",
                    "Costuma aparecer lado a lado com " + origens + " entre pessoas com diários parecidos."));
            v.add(new Variante("col-w2", "descoberta",
                    "Frequentemente conectado a " + origens + " pela comunidade — uma rota diferente a partir do seu histórico."));
            return v;
        }

        v.add(new Variante("col-1", "comunidade",
                "Costuma agradar muito a quem também curtiu " + origens + " — uma descoberta guiada por gostos parecidos."));
        v.add(new Variante("col-2", "descoberta",
                "Muito bem recebido por pessoas que gostaram de " + origens + ", " + qualificadorOrigem(sinal, multiplas) + "."));
        v.add(new Variante("col-3", "conexao",
                "Aparece com frequência entre as escolhas de quem aprovou " + origens + ", abrindo um caminho além das conexões óbvias."));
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

        List<Long> todosIds = combinarIds(f1.sourceMovieIds(), f2.sourceMovieIds());
        NivelSinal sinal = ctx.sinalMaisForte(todosIds);

        // 1. Diretor + Ator (ex.: Scorsese + De Niro)
        if (dir != null && act != null) {
            String diretor = dir.attribute();
            String ator = act.attribute();
            List<String> comuns = intersecaoTitulos(dir.sourceTitles(), act.sourceTitles());
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                String origens = listarTitulos(combinarTitulos(dir.sourceTitles(), act.sourceTitles()));
                v.add(new Variante("da-w1", "combinacao",
                        "Reúne a direção de " + diretor + " e a atuação de " + ator + ", nomes presentes em " + origens + " no seu diário."));
                return v;
            }
            if (!comuns.isEmpty()) {
                String orig = listarTitulos(comuns);
                v.add(new Variante("da-1", "combinacao",
                        "Retoma a parceria entre " + diretor + " na direção e " + ator + " no elenco, dupla que funcionou muito bem para você em " + orig + "."));
                v.add(new Variante("da-2", "pessoa",
                        diretor + " e " + ator + " voltam a se encontrar aqui — dois elementos marcantes de " + orig + ", que você " + verboPositivo(sinal, comuns.size() > 1) + "."));
                v.add(new Variante("da-3", "conexao",
                        "Une a assinatura de " + diretor + " à presença de " + ator + ", seguindo de perto a linha de " + orig + "."));
            } else {
                String origDir = listarTitulos(dir.sourceTitles());
                String origAct = listarTitulos(act.sourceTitles());
                v.add(new Variante("da-sep1", "combinacao",
                        "Une a direção de " + diretor + " (de " + origDir + ") à presença de " + ator + " (de " + origAct + "), cruzando dois fios fortes do seu histórico."));
                v.add(new Variante("da-sep2", "pessoa",
                        diretor + " na direção e " + ator + " no elenco conectam esta sugestão ao que você aprovou em " + origDir + " e " + origAct + "."));
            }
            return v;
        }

        // 2. Franquia + Diretor ou Ator
        if (fra != null && (dir != null || act != null)) {
            String franquia = fra.attribute();
            String origens = listarTitulos(combinarTitulos(fra.sourceTitles(), (dir != null ? dir : act).sourceTitles()));
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                String detalhe = dir != null ? "com a direção de " + dir.attribute() : "com " + act.attribute() + " no elenco";
                v.add(new Variante("fa-w1", "franquia",
                        "Segue no universo de " + franquia + " " + detalhe + ", ligado a " + origens + " no seu diário."));
                return v;
            }
            if (dir != null) {
                v.add(new Variante("fd-1", "franquia",
                        "Expande o universo de " + franquia + " mantendo a direção de " + dir.attribute() + ", como em " + origens + "."));
                v.add(new Variante("fd-2", "combinacao",
                        "Combina a continuidade de " + franquia + " com a direção de " + dir.attribute() + ", presente em " + origens + "."));
            } else {
                v.add(new Variante("fa-1", "franquia",
                        "Retoma o universo de " + franquia + " com " + act.attribute() + " no elenco, seguindo " + origens + ", que você " + verboPositivo(sinal, false) + "."));
                v.add(new Variante("fa-2", "combinacao",
                        "Mantém o elo com " + franquia + " e traz " + act.attribute() + " de volta, na linha de " + origens + "."));
            }
            return v;
        }

        // 3. Diretor + Gênero
        if (dir != null && gen != null) {
            String diretor = dir.attribute();
            String genExpr = expressaoGenero(gen.attribute());
            String origens = listarTitulos(combinarTitulos(dir.sourceTitles(), gen.sourceTitles()));
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                v.add(new Variante("dg-w1", "direcao",
                        "Combina a direção de " + diretor + " com " + genExpr + ", pontos em comum com " + origens + " no seu diário."));
                return v;
            }
            v.add(new Variante("dg-1", "combinacao",
                    "Reúne a direção de " + diretor + " a " + genExpr + ", na linha de " + origens + ", que você " + verboPositivo(sinal, dir.sourceTitles().size() > 1) + "."));
            v.add(new Variante("dg-2", "direcao",
                    "Traz novamente " + diretor + " no comando em " + genExpr + ", combinação que se destacou em " + origens + "."));
            v.add(new Variante("dg-3", "pessoa",
                    diretor + " volta a explorar " + genExpr + " aqui — um caminho bem alinhado ao seu histórico com " + origens + "."));
            return v;
        }

        // 4. Ator + Gênero
        if (act != null && gen != null) {
            String ator = act.attribute();
            String genExpr = expressaoGenero(gen.attribute());
            String origens = listarTitulos(combinarTitulos(act.sourceTitles(), gen.sourceTitles()));
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                v.add(new Variante("ag-w1", "elenco",
                        "Junta " + ator + " a " + genExpr + ", elementos presentes em " + origens + " no seu diário."));
                return v;
            }
            v.add(new Variante("ag-1", "combinacao",
                    "Junta " + ator + " a " + genExpr + ", combinação alinhada a " + origens + ", que você " + verboPositivo(sinal, act.sourceTitles().size() > 1) + "."));
            v.add(new Variante("ag-2", "pessoa",
                    ator + " reaparece no terreno de " + genExpr + ", criando uma boa ponte com " + origens + "."));
            v.add(new Variante("ag-3", "conexao",
                    "Conecta o elenco de " + origens + " (" + ator + ") ao mesmo terreno de " + genExpr + " que teve boa recepção sua."));
            return v;
        }

        // 5. Diretor / Ator / Gênero + CO_LIKED
        if (col != null) {
            String origCol = listarTitulos(col.sourceTitles());
            List<Variante> v = new ArrayList<>();
            if (sinal == NivelSinal.ASSISTIU) {
                v.add(new Variante("cl-w1", "comunidade",
                        "Além de compartilhar elementos com " + origCol + ", costuma aparecer associado a esse filme na comunidade."));
                return v;
            }
            if (dir != null) {
                v.add(new Variante("dc-1", "combinacao",
                        "Além da direção de " + dir.attribute() + " (como em " + listarTitulos(dir.sourceTitles()) + "), costuma agradar muito a quem curtiu " + origCol + "."));
                v.add(new Variante("dc-2", "comunidade",
                        "Muito bem recebido por quem gostou de " + origCol + " e ainda traz a assinatura de " + dir.attribute() + " na direção."));
            } else if (act != null) {
                v.add(new Variante("ac-1", "combinacao",
                        "Traz " + act.attribute() + " no elenco e aparece com força entre os favoritos de quem também curtiu " + origCol + "."));
                v.add(new Variante("ac-2", "comunidade",
                        "Costuma conquistar quem aprovou " + origCol + ", reforçado pela presença de " + act.attribute() + "."));
            } else if (gen != null) {
                String genExpr = expressaoGenero(gen.attribute());
                v.add(new Variante("gc-1", "comunidade",
                        "Costuma agradar quem curtiu " + origCol + " e conversa com seu interesse por " + genExpr + "."));
                v.add(new Variante("gc-2", "combinacao",
                        "Além de explorar " + genExpr + ", é uma recomendação frequente entre pessoas que também aprovaram " + origCol + "."));
            }
            if (!v.isEmpty()) return v;
        }

        return variantesSimples(f1, ctx);
    }

    private List<Variante> variantesComQuestionario(ExplanationFactor principal, String motivoQuiz, Contexto ctx) {
        NivelSinal sinal = ctx.sinalMaisForte(principal.sourceMovieIds());
        String origens = listarTitulos(principal.sourceTitles());
        List<Variante> v = new ArrayList<>();

        if (principal.type() == ConnectionType.DIRECTOR) {
            v.add(new Variante("qd-1", "perfil",
                    "Conversa com sua preferência por " + motivoQuiz + " e ainda traz a direção de " + principal.attribute() + ", como em " + origens + "."));
            v.add(new Variante("qd-2", "combinacao",
                    "Une o estilo de " + motivoQuiz + " que você marcou no perfil à direção de " + principal.attribute() + "."));
            return v;
        }
        if (principal.type() == ConnectionType.ACTOR) {
            v.add(new Variante("qa-1", "perfil",
                    "Alinhado ao seu gosto por " + motivoQuiz + " e conectado a " + origens + " pela presença de " + principal.attribute() + "."));
            v.add(new Variante("qa-2", "combinacao",
                    "Combina seu interesse por " + motivoQuiz + " com " + principal.attribute() + " no elenco, como em " + origens + "."));
            return v;
        }
        if (principal.type() == ConnectionType.CO_LIKED && sinal != NivelSinal.ASSISTIU) {
            v.add(new Variante("qc-1", "perfil",
                    "Combina com sua preferência por " + motivoQuiz + " e costuma agradar quem também curtiu " + origens + "."));
            return v;
        }
        // Para GENRE, evita duplicar o mesmo gênero do questionário e do grafo
        if (principal.type() == ConnectionType.GENRE
                && !normalizar(motivoQuiz).contains(normalizar(principal.attribute()))) {
            v.add(new Variante("qg-1", "perfil",
                    "Alinhado ao que você marcou sobre " + motivoQuiz + " e próximo de " + origens + " no seu histórico."));
            return v;
        }
        return variantesSimples(principal, ctx);
    }

    // ==================== SELEÇÃO DETERMINÍSTICA COM VARIAÇÃO ====================

    private String escolherVariante(List<Variante> opcoes,
                                    Long movieId,
                                    int indice,
                                    Deque<String> templatesRecentes,
                                    Deque<String> aberturasRecentes) {
        if (opcoes.size() == 1) {
            registrarUso(opcoes.get(0), templatesRecentes, aberturasRecentes);
            return opcoes.get(0).texto();
        }
        int base = Math.floorMod(Objects.hashCode(movieId) * 31 + indice * 17, opcoes.size());

        // 1ª tentativa: evita tanto template repetido quanto mesma abertura consecutiva
        for (int passo = 0; passo < opcoes.size(); passo++) {
            Variante cand = opcoes.get((base + passo) % opcoes.size());
            if (!templatesRecentes.contains(cand.id()) && !aberturasRecentes.contains(cand.abertura())) {
                registrarUso(cand, templatesRecentes, aberturasRecentes);
                return cand.texto();
            }
        }
        // 2ª tentativa: evita ao menos repetir o mesmo template
        for (int passo = 0; passo < opcoes.size(); passo++) {
            Variante cand = opcoes.get((base + passo) % opcoes.size());
            if (!templatesRecentes.contains(cand.id())) {
                registrarUso(cand, templatesRecentes, aberturasRecentes);
                return cand.texto();
            }
        }
        // 3ª tentativa: escolhe o template menos recentemente usado (nunca repete o card imediatamente anterior)
        Variante menosRecente = opcoes.get(base);
        int piorRecencia = Integer.MAX_VALUE;
        List<String> ordemUso = new ArrayList<>(templatesRecentes);
        for (int passo = 0; passo < opcoes.size(); passo++) {
            Variante cand = opcoes.get((base + passo) % opcoes.size());
            int pos = ordemUso.lastIndexOf(cand.id());
            if (pos < piorRecencia) {
                piorRecencia = pos;
                menosRecente = cand;
            }
        }
        registrarUso(menosRecente, templatesRecentes, aberturasRecentes);
        return menosRecente.texto();
    }

    private static void registrarUso(Variante escolhida, Deque<String> templates, Deque<String> aberturas) {
        templates.addLast(escolhida.id());
        while (templates.size() > JANELA_TEMPLATES) templates.removeFirst();
        aberturas.addLast(escolhida.abertura());
        while (aberturas.size() > JANELA_ABERTURAS) aberturas.removeFirst();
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

    private static String listarTitulos(List<String> titulos) {
        if (titulos == null || titulos.isEmpty()) return "seu histórico";
        if (titulos.size() == 1) return titulos.get(0);
        if (titulos.size() == 2) return titulos.get(0) + " e " + titulos.get(1);
        return titulos.get(0) + ", " + titulos.get(1) + " e outros títulos";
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

    private static String normalizar(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    private static String capitalizar(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
