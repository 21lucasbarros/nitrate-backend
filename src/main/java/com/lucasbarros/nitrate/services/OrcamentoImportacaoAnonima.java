package com.lucasbarros.nitrate.services;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Quantos filmes e séries novos os visitantes sem login podem importar do TMDB, somando todos,
 * na última hora. Um robô espalhado por centenas de IPs não passa disso, por mais IPs que use
 * (por IP ele nem chegaria perto do limite do RateLimitFilter).
 *
 * Janela deslizante exata: guarda o horário de cada reserva da última hora, e uma nova só entra
 * se houver menos que a capacidade. Conferir e reservar acontecem sob a mesma trava, então duas
 * requisições ao mesmo tempo não passam do teto. ReentrantLock e não synchronized pelo mesmo
 * motivo da TravaPorChave (virtual threads).
 *
 * Fica em memória, como o RateLimiter: reiniciar zera (no pior caso, mais uma capacidade cheia por
 * deploy) e, com mais de uma instância da API, cada uma teria o seu (hoje há uma só).
 */
@Component
public class OrcamentoImportacaoAnonima {

    private static final Logger log = LoggerFactory.getLogger(OrcamentoImportacaoAnonima.class);

    static final Duration JANELA = Duration.ofHours(1);
    // esgotado, avisa no log no máximo uma vez nesse intervalo (com quantas recusas houve)
    private static final Duration INTERVALO_AVISO = Duration.ofMinutes(5);

    /**
     * Uma reserva feita: quem reservou pode devolvê-la (uma vez só) se a importação não chegou ao
     * TMDB. Guarda o horário que entrou na fila; duas reservas do mesmo milissegundo são iguais para
     * a janela, então devolver uma ou outra deixa a fila no mesmo estado.
     */
    public final class Reserva {
        private final long em;
        private boolean devolvida; // lido e alterado só sob a trava

        private Reserva(long em) {
            this.em = em;
        }

        public void devolver() {
            OrcamentoImportacaoAnonima.this.devolver(this);
        }
    }

    private final int capacidade;
    private final Clock clock;
    private final ReentrantLock trava = new ReentrantLock();
    private final ArrayDeque<Long> reservas = new ArrayDeque<>();
    private long ultimoAviso;
    private int recusasDesdeOAviso;

    @Autowired
    public OrcamentoImportacaoAnonima(@Value("${importacao.anonima.por-hora:60}") int capacidade) {
        this(capacidade, Clock.systemUTC());
    }

    OrcamentoImportacaoAnonima(int capacidade, Clock clock) {
        if (capacidade <= 0) throw new IllegalStateException("importacao.anonima.por-hora precisa ser maior que zero");
        this.capacidade = capacidade;
        this.clock = clock;
        this.ultimoAviso = clock.millis() - INTERVALO_AVISO.toMillis();
    }

    /** reserva uma importação; vazio se a última hora já teve a capacidade toda */
    public Optional<Reserva> reservar() {
        trava.lock();
        try {
            long agora = clock.millis();
            descartarVencidas(agora);
            if (reservas.size() >= capacidade) {
                avisarEsgotado(agora);
                return Optional.empty();
            }
            reservas.addLast(agora);
            return Optional.of(new Reserva(agora));
        } finally {
            trava.unlock();
        }
    }

    private void devolver(Reserva reserva) {
        trava.lock();
        try {
            if (reserva.devolvida) return;
            reserva.devolvida = true;
            // vencida, ela já saiu da fila (ou vai sair): tirar outra do mesmo horário seria igual,
            // mas não há o que devolver
            descartarVencidas(clock.millis());
            reservas.removeFirstOccurrence(reserva.em);
        } finally {
            trava.unlock();
        }
    }

    /** quantas reservas a última hora teve (para os testes e o log) */
    int usadas() {
        trava.lock();
        try {
            descartarVencidas(clock.millis());
            return reservas.size();
        } finally {
            trava.unlock();
        }
    }

    // a fila está em ordem de horário: as vencidas ficam no começo
    private void descartarVencidas(long agora) {
        long limite = agora - JANELA.toMillis();
        while (!reservas.isEmpty() && reservas.peekFirst() <= limite) reservas.pollFirst();
    }

    private void avisarEsgotado(long agora) {
        recusasDesdeOAviso++;
        if (agora - ultimoAviso < INTERVALO_AVISO.toMillis()) return;
        log.warn("Importações sem login esgotadas ({} na última hora); {} recusada(s) desde o último aviso",
                capacidade, recusasDesdeOAviso);
        ultimoAviso = agora;
        recusasDesdeOAviso = 0;
    }
}
