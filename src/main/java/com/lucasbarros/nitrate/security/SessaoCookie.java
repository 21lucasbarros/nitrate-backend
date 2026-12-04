package com.lucasbarros.nitrate.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * A sessão do site num cookie HttpOnly: o JavaScript da página não lê o token, então um XSS não
 * consegue levá-lo embora. O app do celular continua mandando o token no header Authorization.
 * Como o navegador manda o cookie sozinho, as requisições que alteram algo e chegam só com ele
 * passam pela conferência de CSRF (CsrfSessaoFilter).
 */
@Component
public class SessaoCookie {

    public static final String NOME = "nitrate_session";
    /** o site manda este header com "web": recebe a sessão só no cookie, sem o token no corpo */
    public static final String HEADER_CLIENTE = "X-Nitrate-Client";
    public static final String HEADER_CSRF = "X-Nitrate-CSRF";

    private final String dominio;
    private final boolean seguro;
    private final JwtService jwtService;

    public SessaoCookie(@Value("${app.cookie.domain:}") String dominio,
                        @Value("${app.cookie.secure:true}") boolean seguro,
                        JwtService jwtService) {
        this.dominio = dominio == null ? "" : dominio.trim();
        this.seguro = seguro;
        this.jwtService = jwtService;
    }

    /** cookie com o token, valendo até o token vencer */
    public ResponseCookie criar(String token) {
        Duration validade = Duration.between(Instant.now(), jwtService.ler(token).expiraEm());
        return base(token).maxAge(validade.isNegative() ? Duration.ZERO : validade).build();
    }

    /** apaga o cookie no navegador (mesmo nome, domínio e caminho, com Max-Age=0) */
    public ResponseCookie limpar() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String valor) {
        ResponseCookie.ResponseCookieBuilder cookie = ResponseCookie.from(NOME, valor)
                .httpOnly(true)
                .secure(seguro)
                .sameSite("Lax")
                .path("/");
        if (!dominio.isEmpty()) cookie.domain(dominio);
        return cookie;
    }

    public static boolean clienteWeb(HttpServletRequest request) {
        return "web".equalsIgnoreCase(request.getHeader(HEADER_CLIENTE));
    }

    /** o token do header Authorization (tem prioridade) ou, sem ele, o do cookie; nulo sem nenhum */
    public static String token(HttpServletRequest request) {
        String bearer = tokenDoHeader(request);
        return bearer != null ? bearer : tokenDoCookie(request);
    }

    public static String tokenDoHeader(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        return header != null && header.startsWith("Bearer ") ? header.substring(7) : null;
    }

    public static String tokenDoCookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (NOME.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
