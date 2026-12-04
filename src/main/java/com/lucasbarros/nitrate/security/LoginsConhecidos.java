package com.lucasbarros.nitrate.security;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * De quais IPs cada conta já entrou com sucesso nos últimos dias. Quando alguém erra a senha de uma
 * conta de propósito, de muitos IPs, até estourar o teto da conta (AuthService), a dona continua
 * entrando dos IPs em que já entrou antes; os outros recebem 429. Fica em memória, como o
 * RateLimiter: reiniciar a API esquece tudo, e o pior caso é a dona esperar a janela passar.
 */
@Component
public class LoginsConhecidos {

    static final Duration VALIDADE = Duration.ofDays(30);
    static final int ENTRADAS_MAX = 100_000;

    private final Map<String, Instant> ultimoLogin = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginsConhecidos() {
        this(Clock.systemUTC());
    }

    LoginsConhecidos(Clock clock) {
        this.clock = clock;
    }

    public void registrar(Long userId, String ip) {
        Instant agora = clock.instant();
        if (ultimoLogin.size() >= ENTRADAS_MAX && !ultimoLogin.containsKey(chave(userId, ip))) abrirEspaco(agora);
        ultimoLogin.put(chave(userId, ip), agora);
    }

    public boolean conhecido(Long userId, String ip) {
        Instant visto = ultimoLogin.get(chave(userId, ip));
        return visto != null && visto.plus(VALIDADE).isAfter(clock.instant());
    }

    // primeiro os vencidos; se não bastar, os logins mais antigos (cada um é só um IP de confiança a menos)
    private void abrirEspaco(Instant agora) {
        ultimoLogin.values().removeIf(visto -> !visto.plus(VALIDADE).isAfter(agora));
        int excesso = ultimoLogin.size() - ENTRADAS_MAX * 9 / 10;
        if (excesso <= 0) return;
        ultimoLogin.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.naturalOrder()))
                .limit(excesso)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(ultimoLogin::remove);
    }

    private static String chave(Long userId, String ip) {
        return userId + "|" + ip;
    }
}
