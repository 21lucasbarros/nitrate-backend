package com.lucasbarros.nitrate.services;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Uma trava por chave (ex.: o id do filme no TMDB): duas requisições para o mesmo filme esperam
 * uma pela outra, mas filmes diferentes importam em paralelo. Com uma trava só para tudo, uma
 * importação lenta no TMDB fazia todas as outras esperarem. A trava some do mapa quando ninguém
 * mais a usa.
 * ReentrantLock e não synchronized: com virtual threads, um synchronized que espera a rede
 * prende a thread do sistema.
 */
final class TravaPorChave<K> {

    private static final class Trava {
        final ReentrantLock lock = new ReentrantLock();
        int usos; // alterado só dentro do compute do mapa
    }

    private final Map<K, Trava> travas = new ConcurrentHashMap<>();

    <T> T executar(K chave, Supplier<T> tarefa) {
        Trava trava = travas.compute(chave, (k, atual) -> {
            Trava t = atual == null ? new Trava() : atual;
            t.usos++;
            return t;
        });
        trava.lock.lock();
        try {
            return tarefa.get();
        } finally {
            trava.lock.unlock();
            travas.computeIfPresent(chave, (k, atual) -> --atual.usos == 0 ? null : atual);
        }
    }

    int tamanho() {
        return travas.size();
    }
}
