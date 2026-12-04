package com.lucasbarros.nitrate.config;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * As tarefas em segundo plano (@Async e as conferências de conquistas): expandir o grafo, conferir
 * conquistas, preencher datas de estreia. Sem isto, o Spring criaria uma thread por tarefa, sem
 * limite, e uma rajada de reviews viraria milhares de importações do TMDB ao mesmo tempo. Aqui são
 * poucas threads e uma fila com teto; com a fila cheia, a tarefa é descartada com um aviso no log
 * (nada disso é essencial: o cron diário de /admin/expand-graph retoma o grafo, e a próxima
 * review confere as conquistas de novo). O @Async usa este executor pelo AsyncConfig.
 */
@Component
public class SegundoPlano {

    private static final Logger log = LoggerFactory.getLogger(SegundoPlano.class);

    private final ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();

    public SegundoPlano(@Value("${app.async.threads:4}") int threads,
                        @Value("${app.async.queue:500}") int fila) {
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setQueueCapacity(fila);
        executor.setThreadNamePrefix("segundo-plano-");
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.initialize();
    }

    /** põe a tarefa na fila; false (e um aviso no log) se a fila estiver cheia */
    public boolean enviar(Runnable tarefa, String descricao) {
        try {
            executor.execute(tarefa);
            return true;
        } catch (TaskRejectedException e) {
            log.warn("fila de segundo plano cheia; tarefa descartada: {}", descricao);
            return false;
        }
    }

    @PreDestroy
    void encerrar() {
        executor.shutdown();
    }
}
