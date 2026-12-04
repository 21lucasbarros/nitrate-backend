package com.lucasbarros.nitrate.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.AsyncConfigurer;

import java.util.concurrent.Executor;

/**
 * Os métodos @Async rodam no SegundoPlano (poucas threads, fila com teto). Separado dele porque o
 * Spring Boot embrulha os AsyncConfigurer num objeto próprio, e quem injeta o SegundoPlano pelo
 * tipo não o encontraria.
 */
@Configuration
public class AsyncConfig implements AsyncConfigurer {

    private final SegundoPlano segundoPlano;

    public AsyncConfig(SegundoPlano segundoPlano) {
        this.segundoPlano = segundoPlano;
    }

    /** quem chama um método @Async nunca recebe erro, mesmo com a fila cheia (a tarefa é descartada) */
    @Override
    public Executor getAsyncExecutor() {
        return tarefa -> segundoPlano.enviar(tarefa, "@Async");
    }
}
