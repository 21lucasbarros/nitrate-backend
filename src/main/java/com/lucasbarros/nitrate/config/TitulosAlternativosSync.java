package com.lucasbarros.nitrate.config;

import com.lucasbarros.nitrate.services.TitulosAlternativos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Os títulos em outras línguas dos filmes e séries do catálogo (TitulosAlternativos), para a busca
 * local achar "Cadena perpetua" mesmo com o TMDB fora. Na subida e depois a cada hora (pegando o que
 * foi importado nesse meio-tempo), numa thread própria, um título de cada vez com uma pausa entre eles.
 */
@Component
public class TitulosAlternativosSync implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(TitulosAlternativosSync.class);

    private static final Duration INTERVALO = Duration.ofHours(1);

    @Autowired private TitulosAlternativos titulosAlternativos;

    // 250 ms: umas 240 chamadas por minuto, uma fração do orçamento do TMDB (TmdbOrcamento)
    @Value("${app.titulos-alternativos.pausa-ms:250}")
    private long pausaMs;

    @Override
    public void run(ApplicationArguments args) {
        Thread.ofVirtual().name("titulos-alternativos").start(this::preencher);
    }

    private void preencher() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                int preenchidos = titulosAlternativos.preencherCatalogo(pausaMs);
                if (preenchidos > 0) log.info("títulos em outras línguas: {} filmes e séries preenchidos", preenchidos);
                Thread.sleep(INTERVALO);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                log.warn("não foi possível preencher os títulos em outras línguas agora; tenta de novo em {}", INTERVALO, e);
                try {
                    Thread.sleep(INTERVALO);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }
}
