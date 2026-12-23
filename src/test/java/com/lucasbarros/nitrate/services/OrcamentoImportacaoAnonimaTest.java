package com.lucasbarros.nitrate.services;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrcamentoImportacaoAnonimaTest {

    /** relógio que só anda quando o teste manda */
    static class RelogioManual extends Clock {
        private volatile Instant agora = Instant.parse("2026-01-01T00:00:00Z");
        void avancar(Duration d) { agora = agora.plus(d); }
        @Override public Instant instant() { return agora; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
    }

    private final RelogioManual relogio = new RelogioManual();
    private final OrcamentoImportacaoAnonima orcamento = new OrcamentoImportacaoAnonima(60, relogio);

    @Test
    void aceitaAteACapacidadeERecusaADepois() {
        for (int i = 1; i <= 60; i++) assertTrue(orcamento.reservar().isPresent(), "reserva " + i);
        assertFalse(orcamento.reservar().isPresent());
        assertEquals(60, orcamento.usadas());
    }

    @Test
    void reservaComMaisDeUmaHoraLiberaUmaVaga() {
        for (int i = 0; i < 60; i++) orcamento.reservar();
        relogio.avancar(Duration.ofMinutes(59).plusSeconds(59));
        assertFalse(orcamento.reservar().isPresent());

        relogio.avancar(Duration.ofSeconds(1)); // agora as 60 têm exatamente uma hora
        assertTrue(orcamento.reservar().isPresent());
    }

    @Test
    void janelaDesliza() {
        // 30 no começo e 30 aos 40 minutos: na virada da hora só as 30 primeiras vencem
        for (int i = 0; i < 30; i++) orcamento.reservar();
        relogio.avancar(Duration.ofMinutes(40));
        for (int i = 0; i < 30; i++) orcamento.reservar();
        assertFalse(orcamento.reservar().isPresent());

        relogio.avancar(Duration.ofMinutes(20));
        assertEquals(30, orcamento.usadas());
        for (int i = 0; i < 30; i++) assertTrue(orcamento.reservar().isPresent());
        assertFalse(orcamento.reservar().isPresent()); // janela fixa deixaria passar o dobro aqui
    }

    @Test
    void nuncaPassaDaCapacidadeEmQualquerHora() {
        // uma tentativa por minuto durante três horas: nenhuma hora corrida tem mais de 60 aceitas
        OrcamentoImportacaoAnonima pequeno = new OrcamentoImportacaoAnonima(10, relogio);
        List<Instant> aceitas = new ArrayList<>();
        for (int minuto = 0; minuto < 180; minuto++) {
            for (int i = 0; i < 3; i++) if (pequeno.reservar().isPresent()) aceitas.add(relogio.instant());
            relogio.avancar(Duration.ofMinutes(1));
        }
        for (Instant inicio : aceitas) {
            long naHora = aceitas.stream().filter(t -> !t.isBefore(inicio) && t.isBefore(inicio.plus(Duration.ofHours(1)))).count();
            assertTrue(naHora <= 10, "hora a partir de " + inicio + " teve " + naHora);
        }
    }

    @Test
    void duzentasThreadsAoMesmoTempoReservamExatamenteACapacidade() throws Exception {
        ExecutorService threads = Executors.newFixedThreadPool(32);
        CountDownLatch largada = new CountDownLatch(1);
        List<Future<Boolean>> resultados = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            resultados.add(threads.submit(() -> {
                largada.await();
                return orcamento.reservar().isPresent();
            }));
        }
        largada.countDown();
        int aceitas = 0;
        for (Future<Boolean> r : resultados) if (r.get(10, TimeUnit.SECONDS)) aceitas++;
        threads.shutdown();

        assertEquals(60, aceitas);
        assertEquals(60, orcamento.usadas());
    }

    @Test
    void devolverLiberaSoAQuelaReservaEUmaVezSo() {
        Optional<OrcamentoImportacaoAnonima.Reserva> primeira = orcamento.reservar();
        relogio.avancar(Duration.ofMinutes(30));
        for (int i = 0; i < 59; i++) orcamento.reservar();
        assertFalse(orcamento.reservar().isPresent());

        primeira.orElseThrow().devolver();
        primeira.orElseThrow().devolver(); // repetir não devolve uma reserva de outra requisição
        assertEquals(59, orcamento.usadas());

        // a vaga devolvida era a das 00:00; as outras 59 (00:30) continuam valendo até 01:30
        assertTrue(orcamento.reservar().isPresent());
        assertFalse(orcamento.reservar().isPresent());
        relogio.avancar(Duration.ofMinutes(30));
        assertEquals(60, orcamento.usadas());
    }

    @Test
    void devolverReservaVencidaNaoTiraOutra() {
        Optional<OrcamentoImportacaoAnonima.Reserva> antiga = orcamento.reservar();
        relogio.avancar(Duration.ofHours(1));
        orcamento.reservar();
        antiga.orElseThrow().devolver();
        assertEquals(1, orcamento.usadas());
    }

    @Test
    void componenteNovoComecaZerado() {
        // é o que acontece quando o backend reinicia: o contador fica só na memória
        for (int i = 0; i < 60; i++) orcamento.reservar();
        assertFalse(orcamento.reservar().isPresent());

        OrcamentoImportacaoAnonima recriado = new OrcamentoImportacaoAnonima(60, relogio);
        assertEquals(0, recriado.usadas());
        assertTrue(recriado.reservar().isPresent());
    }

    @Test
    void capacidadePrecisaSerPositiva() {
        assertThrows(IllegalStateException.class, () -> new OrcamentoImportacaoAnonima(0, relogio));
    }
}
