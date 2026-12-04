package com.lucasbarros.nitrate.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * O IP de quem fez a requisição, para os limites de tentativas. Cada proxy na frente da API
 * acrescenta, no fim do X-Forwarded-For, o IP de quem se conectou a ele. O começo da lista vem de
 * quem fez a requisição e pode ser inventado (mandar um IP diferente a cada tentativa fugiria dos
 * limites), então só valem as posições escritas pelos proxies em que confiamos: com N proxies
 * (app.trusted-proxies), o IP do cliente é o N-ésimo a partir do fim. Com 0 (a API exposta direto),
 * o header é ignorado e vale o endereço da conexão.
 */
@Component
public class ClientIp {

    private final int proxiesConfiaveis;

    public ClientIp(@Value("${app.trusted-proxies:1}") int proxiesConfiaveis) {
        if (proxiesConfiaveis < 0) throw new IllegalStateException("app.trusted-proxies não pode ser negativo");
        this.proxiesConfiaveis = proxiesConfiaveis;
    }

    public String de(HttpServletRequest request) {
        if (proxiesConfiaveis == 0) return request.getRemoteAddr();
        String encaminhado = request.getHeader("X-Forwarded-For");
        if (encaminhado == null || encaminhado.isBlank()) return request.getRemoteAddr();
        String[] ips = encaminhado.split(",");
        // menos posições do que proxies: a requisição não passou por todos, e a primeira é a mais distante que temos
        String ip = ips[Math.max(0, ips.length - proxiesConfiaveis)].trim();
        return ip.isEmpty() ? request.getRemoteAddr() : ip;
    }
}
