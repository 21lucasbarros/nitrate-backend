package com.lucasbarros.nitrate.security;

import com.lucasbarros.nitrate.security.RateLimitFilter.Regra;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Limite por conta logada nas rotas que escrevem no banco e disparam trabalho em segundo plano
 * (TMDB, conquistas, notificações): importação do Letterboxd, reviews e registros de séries,
 * comentários e listas. Pela conta, e não pelo IP: trocar de IP não ajuda quem quer abusar.
 * Roda depois do JwtAuthenticationFilter; sem login não conta nada (a rota responde 401 depois).
 *
 * Não é @Component pelo mesmo motivo do RateLimitFilter: o SecurityConfig cria e posiciona.
 */
public class LimitePorUsuarioFilter extends OncePerRequestFilter {

    private record Rota(String metodo, Pattern caminho, List<Regra> regras) {}

    static final Regra IMPORTACAO_MINUTO = new Regra("u-importacao", 10, Duration.ofMinutes(1));
    static final Regra IMPORTACAO_DIA = new Regra("u-importacao-dia", 100, Duration.ofDays(1));
    // convites de review em conjunto saem com a review (o "assisti com"): o mesmo limite vale para eles
    static final Regra REVIEWS = new Regra("u-reviews", 30, Duration.ofMinutes(1));
    static final Regra COMENTARIOS = new Regra("u-comentarios", 20, Duration.ofMinutes(1));
    static final Regra LISTAS = new Regra("u-listas", 60, Duration.ofMinutes(1));

    private static final List<Rota> ROTAS = List.of(
            new Rota("POST", Pattern.compile("^/import/letterboxd$"), List.of(IMPORTACAO_MINUTO, IMPORTACAO_DIA)),
            new Rota("POST", Pattern.compile("^/(series/)?reviews$"), List.of(REVIEWS)),
            new Rota("PUT", Pattern.compile("^/(series/)?reviews/\\d+$"), List.of(REVIEWS)),
            new Rota("POST", Pattern.compile("^/(series/)?reviews/invites/\\d+/(accept|decline)$"), List.of(REVIEWS)),
            new Rota("POST", Pattern.compile("^/(series/)?reviews/\\d+/comments$|^/lists/\\d+/comments$"), List.of(COMENTARIOS)),
            new Rota("POST", Pattern.compile("^/lists$|^/lists/\\d+/movies/\\d+$"), List.of(LISTAS)),
            new Rota("PUT", Pattern.compile("^/lists/\\d+$"), List.of(LISTAS)));

    private final RateLimiter rateLimiter;

    public LimitePorUsuarioFilter(RateLimiter rateLimiter) {
        this.rateLimiter = rateLimiter;
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        Long userId = UsuarioAtual.id();
        if (userId != null) {
            String caminho = Caminho.de(request);
            for (Regra regra : regrasPara(request.getMethod(), caminho)) {
                if (!rateLimiter.tentar(regra.nome() + ":" + userId, regra.limite(), regra.janela())) {
                    RateLimitFilter.responderMuitasTentativas(response, caminho, regra.janela());
                    return;
                }
            }
        }
        filterChain.doFilter(request, response);
    }

    static List<Regra> regrasPara(String metodo, String caminho) {
        for (Rota rota : ROTAS) {
            if (rota.metodo().equals(metodo) && rota.caminho().matcher(caminho).matches()) return rota.regras();
        }
        return List.of();
    }
}
