package com.lucasbarros.nitrate.services;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * O teto de registros por pessoa no feed (/users/me/feed e /users/me/series-feed). Sem o
 * `perPerson`, ninguém é cortado e o feed fica igual ao de antes; com ele, o teto fica entre 1 e o
 * tamanho do feed.
 */
class FeedPorPessoaTest {

    @Test
    void semTetoNinguemECortado() {
        assertEquals(30, SocialService.tetoPorPessoa(null, 30));
    }

    @Test
    void zeroViraUm() {
        assertEquals(1, SocialService.tetoPorPessoa(0, 30));
    }

    @Test
    void negativoViraUm() {
        assertEquals(1, SocialService.tetoPorPessoa(-5, 30));
    }

    @Test
    void maiorQueOFeedFicaNoTamanhoDoFeed() {
        assertEquals(30, SocialService.tetoPorPessoa(100, 30));
    }

    @Test
    void valorValidoFicaComoVeio() {
        assertEquals(3, SocialService.tetoPorPessoa(3, 30));
        assertEquals(30, SocialService.tetoPorPessoa(30, 30));
    }
}
