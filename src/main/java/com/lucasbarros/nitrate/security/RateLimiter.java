package com.lucasbarros.nitrate.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Contador de tentativas por chave em janelas fixas ("login:ana" -> 3 nesta janela de 15 min).
 * Fica em memória: a API roda numa instância só, e reiniciar zera os contadores (aceitável
 * para frear força bruta e abuso; não é cota de cobrança).
 */
@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    // acima disso, as janelas vencidas são descartadas (no máximo uma vez por INTERVALO_LIMPEZA,
    // para a limpeza, que percorre o mapa todo, não rodar a cada tentativa)
    private static final int CHAVES_ANTES_DE_LIMPAR = 10_000;
    private static final Duration INTERVALO_LIMPEZA = Duration.ofSeconds(30);
    // teto da memória. Janelas ativas nunca são descartadas (isso zeraria o bloqueio de quem está
    // tentando força bruta); com o mapa cheio só de janelas ativas, chaves novas deixam de ser guardadas
    static final int CHAVES_MAX = 200_000;

    private record Janela(Instant inicio, Duration duracao, int contagem) {
        boolean vencida(Instant agora) {
            return !agora.isBefore(inicio.plus(duracao));
        }
    }

    private final Map<String, Janela> janelas = new ConcurrentHashMap<>();
    private final AtomicReference<Instant> ultimaLimpeza = new AtomicReference<>(Instant.EPOCH);
    private final Clock clock;

    public RateLimiter() {
        this(Clock.systemUTC());
    }

    RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** conta uma tentativa; false se a chave já passou do limite nesta janela */
    public boolean tentar(String chave, int limite, Duration janela) {
        return registrar(chave, janela) <= limite;
    }

    /** só consulta, sem contar: a chave já atingiu o limite nesta janela? */
    public boolean esgotado(String chave, int limite) {
        Janela atual = janelas.get(chave);
        return atual != null && !atual.vencida(clock.instant()) && atual.contagem() >= limite;
    }

    /** conta uma ocorrência (ex.: senha errada) e devolve quantas já houve nesta janela */
    public int registrar(String chave, Duration janela) {
        Instant agora = clock.instant();
        if (janelas.size() > CHAVES_ANTES_DE_LIMPAR) limparVencidas(agora);
        if (janelas.size() >= CHAVES_MAX && !janelas.containsKey(chave)) {
            // só acontece sob um ataque com centenas de milhares de chaves ativas ao mesmo tempo
            log.warn("limite de tentativas cheio ({} chaves ativas); chave nova não contada", janelas.size());
            return 1;
        }
        return janelas.compute(chave, (k, atual) -> atual == null || atual.vencida(agora)
                ? new Janela(agora, janela, 1)
                : new Janela(atual.inicio(), atual.duracao(), atual.contagem() + 1)).contagem();
    }

    private void limparVencidas(Instant agora) {
        Instant anterior = ultimaLimpeza.get();
        if (agora.isBefore(anterior.plus(INTERVALO_LIMPEZA)) || !ultimaLimpeza.compareAndSet(anterior, agora)) return;
        janelas.values().removeIf(j -> j.vencida(agora));
    }

    int tamanho() {
        return janelas.size();
    }

    public void zerar(String chave) {
        janelas.remove(chave);
    }

    /** zera todas as chaves que começam com `prefixo` (ex.: as falhas de login de uma conta, de todos os IPs) */
    public void zerarPrefixo(String prefixo) {
        janelas.keySet().removeIf(chave -> chave.startsWith(prefixo));
    }
}
