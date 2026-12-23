package com.lucasbarros.nitrate.tmdb;

import com.lucasbarros.nitrate.services.exceptions.OrcamentoTmdbEsgotadoException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Quantas chamadas ao TMDB a API pode fazer por minuto, somando tudo (páginas abertas, buscas,
 * importações, grafo, conquistas). Balde de fichas: enche aos poucos até o teto do minuto, e cada
 * chamada gasta uma. Vazio, a chamada falha na hora com 503, em vez de empilhar requisições
 * esperando o TMDB (e de queimar a cota da chave, que o TMDB pode bloquear).
 */
@Component
public class TmdbOrcamento {

    private final double porMinuto;
    private final Clock clock;
    private final ReentrantLock trava = new ReentrantLock();
    private double fichas;
    private long ultimaRecarga;

    @Autowired
    public TmdbOrcamento(@Value("${tmdb.budget-per-minute:1500}") int porMinuto) {
        this(porMinuto, Clock.systemUTC());
    }

    TmdbOrcamento(int porMinuto, Clock clock) {
        if (porMinuto <= 0) throw new IllegalStateException("tmdb.budget-per-minute precisa ser maior que zero");
        this.porMinuto = porMinuto;
        this.clock = clock;
        this.fichas = porMinuto;
        this.ultimaRecarga = clock.millis();
    }

    /** gasta uma ficha; sem fichas, ServicoIndisponivelException (503) */
    public void consumir() {
        trava.lock();
        try {
            long agora = clock.millis();
            fichas = Math.min(porMinuto, fichas + (agora - ultimaRecarga) * porMinuto / 60_000.0);
            ultimaRecarga = agora;
            if (fichas < 1) {
                throw new OrcamentoTmdbEsgotadoException("O catálogo está recebendo muitas consultas agora. Tente de novo em instantes.");
            }
            fichas -= 1;
        } finally {
            trava.unlock();
        }
    }
}
