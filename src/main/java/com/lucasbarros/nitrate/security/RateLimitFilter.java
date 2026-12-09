package com.lucasbarros.nitrate.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Limite por IP nas rotas públicas que dá para abusar: login e cadastro (força bruta e contas
 * em massa), redefinição de senha e confirmação de e-mail (e-mails em massa e tokens tentados às
 * cegas), qualquer POST em /auth (um teto geral) e as que chamam o TMDB sem login (gastam a cota
 * da chave e importam filmes e séries no banco).
 * O IP vem de ClientIp. O caminho é comparado já decodificado (Caminho): "/auth/%6Cogin" é o login.
 * O limite por conta no login, que não depende do IP, fica no AuthService; os limites por conta
 * logada (reviews, listas, importação), no LimitePorUsuarioFilter.
 *
 * Não é @Component de propósito: o Spring Boot registraria o filtro também fora da cadeia de
 * segurança, antes do CORS, e o 429 chegaria ao navegador como erro de CORS. O SecurityConfig
 * cria e posiciona o filtro logo depois do CORS.
 */
public class RateLimitFilter extends OncePerRequestFilter {

    record Regra(String nome, int limite, Duration janela) {}

    // teto de qualquer POST em /auth por IP, além da regra própria de cada rota
    static final Regra AUTH = new Regra("auth", 60, Duration.ofMinutes(1));
    private static final Regra LOGIN = new Regra("login", 20, Duration.ofMinutes(1));
    static final Regra CADASTRO = new Regra("cadastro", 5, Duration.ofHours(1));
    static final Regra TMDB = new Regra("tmdb", 60, Duration.ofMinutes(1));
    // detalhes, temporadas, pôsteres etc. de uma página já aberta: várias chamadas por página, limite mais folgado
    private static final Regra TMDB_DETALHES = new Regra("tmdb-detalhes", 180, Duration.ofMinutes(1));
    // cada pedido pode disparar um e-mail; tentar tokens às cegas também esbarra aqui
    private static final Regra ESQUECI_SENHA = new Regra("esqueci-senha", 5, Duration.ofHours(1));
    private static final Regra REDEFINIR_SENHA = new Regra("redefinir-senha", 10, Duration.ofMinutes(15));
    private static final Regra REENVIAR_CONFIRMACAO = new Regra("reenviar-confirmacao", 5, Duration.ofHours(1));
    private static final Regra CONFIRMAR_EMAIL = new Regra("confirmar-email", 20, Duration.ofMinutes(15));
    private static final Regra CONFIRMAR_TROCA_EMAIL = new Regra("confirmar-troca-email", 20, Duration.ofMinutes(15));

    // rotas públicas de um filme ou de uma série que consultam o TMDB (com cache, mas um id novo é uma chamada)
    private static final Pattern DETALHES_TMDB = Pattern.compile(
            "^/movies/\\d+/(posters|credits|watch-providers)$"
            + "|^/series/\\d+/(details|seasons/\\d+|backdrops|posters|watch-providers)$"
            + "|^/series/(trending|top-rated)$");

    private final RateLimiter rateLimiter;
    private final ClientIp clientIp;

    public RateLimitFilter(RateLimiter rateLimiter, ClientIp clientIp) {
        this.rateLimiter = rateLimiter;
        this.clientIp = clientIp;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String caminho = Caminho.de(request);
        List<Regra> regras = regrasPara(request.getMethod(), caminho);
        if (!regras.isEmpty()) {
            String ip = clientIp.de(request);
            for (Regra regra : regras) {
                if (!rateLimiter.tentar(regra.nome() + ":" + ip, regra.limite(), regra.janela())) {
                    responderMuitasTentativas(response, caminho, regra.janela());
                    return;
                }
            }
        }
        filterChain.doFilter(request, response);
    }

    /** 429 no formato do StandardError; também usado pelo LimitePorUsuarioFilter */
    static void responderMuitasTentativas(HttpServletResponse response, String caminho, Duration janela) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", String.valueOf(janela.toSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"timestamp\":\"" + Instant.now() + "\",\"status\":429,"
                + "\"error\":\"Muitas tentativas\",\"message\":\"Muitas tentativas em pouco tempo. Espere um pouco e tente de novo.\","
                + "\"path\":\"" + paraJson(caminho) + "\"}");
    }

    /** o caminho decodificado pode ter qualquer caractere: fica só o que não quebra o JSON */
    static String paraJson(String texto) {
        return texto.replaceAll("[\"\\\\\\p{Cntrl}]", "");
    }

    static List<Regra> regrasPara(String metodo, String caminho) {
        List<Regra> regras = new ArrayList<>(2);
        if ("POST".equals(metodo) && caminho.startsWith("/auth/")) {
            regras.add(AUTH);
            switch (caminho) {
                case "/auth/login" -> regras.add(LOGIN);
                case "/auth/register" -> regras.add(CADASTRO);
                case "/auth/forgot-password" -> regras.add(ESQUECI_SENHA);
                case "/auth/reset-password" -> regras.add(REDEFINIR_SENHA);
                case "/auth/resend-verification" -> regras.add(REENVIAR_CONFIRMACAO);
                case "/auth/verify-email" -> regras.add(CONFIRMAR_EMAIL);
                case "/auth/confirm-email-change" -> regras.add(CONFIRMAR_TROCA_EMAIL);
                default -> { }
            }
            return regras;
        }
        // HEAD cai no mesmo controller do GET (só não devolve o corpo): conta igual
        if (!"GET".equals(metodo) && !"HEAD".equals(metodo)) return regras;
        // busca e importação sob demanda no TMDB (o resto de /movies e /series lê só o banco)
        if (caminho.equals("/movies/search") || caminho.startsWith("/movies/tmdb/") || caminho.startsWith("/people/")
                || caminho.equals("/franchises") || caminho.startsWith("/franchises/") || caminho.equals("/search")
                || caminho.equals("/series/search") || caminho.startsWith("/series/tmdb/")) {
            regras.add(TMDB);
        } else if (DETALHES_TMDB.matcher(caminho).matches()) {
            regras.add(TMDB_DETALHES);
        }
        return regras;
    }

}
