package com.lucasbarros.nitrate.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * CSRF para a sessão em cookie. O navegador manda o cookie sozinho, inclusive em requisições que
 * outro site dispara; então, quando a conta veio do cookie e a requisição altera algo, ela precisa
 * trazer o header X-Nitrate-CSRF: 1 (outro site não consegue mandar header próprio sem passar pelo
 * CORS, que só libera as origens do front) e, se tiver Origin, ele precisa ser uma dessas origens.
 * Com o token no header Authorization (o app) não há o que conferir: outro site não tem o token.
 *
 * O logout fica de fora: derrubar a sessão de alguém não ganha nada, e ele responde sempre 204.
 * Roda depois do JwtAuthenticationFilter, que marca de onde veio o token.
 */
public class CsrfSessaoFilter extends OncePerRequestFilter {

    private static final Set<String> METODOS_SEGUROS = Set.of("GET", "HEAD", "OPTIONS");

    private final Set<String> origensPermitidas;

    public CsrfSessaoFilter(List<String> origensPermitidas) {
        this.origensPermitidas = origensPermitidas.stream()
                .map(CsrfSessaoFilter::normalizar)
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        if (precisaConferir(request) && !valida(request)) {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write("{\"timestamp\":\"" + Instant.now() + "\",\"status\":403,"
                    + "\"error\":\"Acesso negado\",\"message\":\"Requisição recusada. Recarregue a página e tente de novo.\","
                    + "\"code\":\"CSRF\",\"path\":\"" + RateLimitFilter.paraJson(Caminho.de(request)) + "\"}");
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean precisaConferir(HttpServletRequest request) {
        return JwtAuthenticationFilter.ORIGEM_COOKIE.equals(request.getAttribute(JwtAuthenticationFilter.ORIGEM))
                && !METODOS_SEGUROS.contains(request.getMethod())
                && !"/auth/logout".equals(Caminho.de(request));
    }

    private boolean valida(HttpServletRequest request) {
        if (!"1".equals(request.getHeader(SessaoCookie.HEADER_CSRF))) return false;
        String origem = request.getHeader(HttpHeaders.ORIGIN);
        return origem == null || origensPermitidas.contains(normalizar(origem));
    }

    /** "https://Nitrate.com.br/" e "https://nitrate.com.br" são a mesma origem */
    private static String normalizar(String origem) {
        String limpa = origem.trim().toLowerCase(Locale.ROOT);
        while (limpa.endsWith("/")) limpa = limpa.substring(0, limpa.length() - 1);
        return limpa;
    }
}
