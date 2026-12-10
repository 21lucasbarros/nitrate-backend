package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Group;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Cache em memória com TTL e política LRU para a busca global.
 * Antes de descartar entradas ativas quando atinge o teto, remove apenas as vencidas;
 * se ainda estiver cheio, remove a entrada menos usada recentemente em vez de limpar o cache inteiro.
 */
@Component
public class InMemorySearchCache implements SearchCache {

    static final int MAX_ENTRADAS = CacheLimitado.MAX_ENTRADAS;

    private record Entrada(List<Group> grupos, Instant expiraEm) {
        boolean vencida(Instant agora) {
            return !expiraEm.isAfter(agora);
        }
    }

    private final int capacidade;
    private final Clock clock;
    private final ReentrantLock trava = new ReentrantLock();
    private final LinkedHashMap<String, Entrada> entradas;

    public InMemorySearchCache() {
        this(MAX_ENTRADAS, Clock.systemUTC());
    }

    InMemorySearchCache(int capacidade, Clock clock) {
        this.capacidade = capacidade;
        this.clock = clock;
        this.entradas = new LinkedHashMap<>(256, 0.75f, true);
    }

    @Override
    public Optional<List<Group>> buscar(String chave) {
        Instant agora = clock.instant();
        trava.lock();
        try {
            Entrada entrada = entradas.get(chave);
            if (entrada == null) return Optional.empty();
            if (entrada.vencida(agora)) {
                entradas.remove(chave);
                return Optional.empty();
            }
            return Optional.of(entrada.grupos());
        } finally {
            trava.unlock();
        }
    }

    @Override
    public void guardar(String chave, List<Group> grupos, Duration ttl) {
        Instant agora = clock.instant();
        trava.lock();
        try {
            if (!entradas.containsKey(chave) && entradas.size() >= capacidade) {
                limparVencidas(agora);
                while (entradas.size() >= capacidade) {
                    Iterator<Map.Entry<String, Entrada>> it = entradas.entrySet().iterator();
                    if (!it.hasNext()) break;
                    it.next();
                    it.remove();
                }
            }
            entradas.put(chave, new Entrada(List.copyOf(grupos), agora.plus(ttl)));
        } finally {
            trava.unlock();
        }
    }

    @Override
    public void limpar() {
        trava.lock();
        try {
            entradas.clear();
        } finally {
            trava.unlock();
        }
    }

    int tamanho() {
        trava.lock();
        try {
            return entradas.size();
        } finally {
            trava.unlock();
        }
    }

    private void limparVencidas(Instant agora) {
        entradas.values().removeIf(e -> e.vencida(agora));
    }
}
