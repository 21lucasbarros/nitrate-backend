package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.security.RateLimiter;
import com.lucasbarros.nitrate.security.UsuarioAtual;
import com.lucasbarros.nitrate.services.exceptions.ImportacaoLimitadaException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Quem abre um filme ou uma série que ainda não está no catálogo pode importá-lo do TMDB? Só para as
 * visitas (GET /movies/tmdb/{id} e /series/tmdb/{id}); o grafo, o Letterboxd e os seeds importam
 * pelo obterOuImportarId, sem passar por aqui.
 *
 * Com login, um limite pela conta (filmes e séries juntos), com chaves próprias no RateLimiter:
 * não mexe na cota de nenhuma outra rota. Sem login (o que inclui a renderização no servidor do
 * Next, que nunca leva a sessão), o orçamento somado de todos os visitantes.
 *
 * Só é chamado quando a importação vai mesmo acontecer: abrir o que já está no banco não conta.
 */
@Component
public class LimiteImportacaoVisita {

    // abrir títulos fora do catálogo é manual (uma filmografia, uma franquia): folga para navegar rápido
    static final int POR_MINUTO = 20;
    static final int POR_DIA = 200;

    @Autowired private OrcamentoImportacaoAnonima orcamentoAnonimo;
    @Autowired private RateLimiter rateLimiter;

    /** autoriza uma importação; devolver() desfaz se ela não chegou a chamar o TMDB */
    public interface Autorizacao {
        void devolver();
    }

    /** autoriza ou lança ImportacaoLimitadaException (429), antes de qualquer chamada ao TMDB */
    public Autorizacao autorizar() {
        Long usuario = UsuarioAtual.id();
        if (usuario == null) {
            OrcamentoImportacaoAnonima.Reserva reserva = orcamentoAnonimo.reservar().orElseThrow(() ->
                    new ImportacaoLimitadaException("Muitos títulos novos foram abertos agora. Entre na sua conta para ver este."));
            return reserva::devolver;
        }
        if (!rateLimiter.tentar("u-importacao-tmdb:" + usuario, POR_MINUTO, Duration.ofMinutes(1))
                || !rateLimiter.tentar("u-importacao-tmdb-dia:" + usuario, POR_DIA, Duration.ofDays(1))) {
            throw new ImportacaoLimitadaException("Você abriu muitos títulos novos em pouco tempo. Tente de novo mais tarde.");
        }
        // o RateLimiter não devolve: uma recusa do TmdbOrcamento (rara) gasta uma da conta
        return () -> { };
    }
}
