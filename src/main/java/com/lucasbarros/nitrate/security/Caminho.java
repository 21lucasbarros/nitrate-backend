package com.lucasbarros.nitrate.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.util.UrlPathHelper;

/**
 * O caminho da requisição como o Spring MVC o enxerga ao escolher o controller: decodificado
 * (%6C vira l), sem o que vem depois de ; e sem a barra final. Os filtros comparam por ele, e
 * não pelo getRequestURI() cru: "/auth/%6Cogin" chega ao login, mas não é igual a "/auth/login".
 */
final class Caminho {

    private static final UrlPathHelper HELPER = new UrlPathHelper();

    static {
        HELPER.setUrlDecode(true);
        HELPER.setRemoveSemicolonContent(true);
    }

    private Caminho() {
    }

    static String de(HttpServletRequest request) {
        String caminho = HELPER.getPathWithinApplication(request);
        while (caminho.length() > 1 && caminho.endsWith("/")) caminho = caminho.substring(0, caminho.length() - 1);
        return caminho.isEmpty() ? "/" : caminho;
    }
}
