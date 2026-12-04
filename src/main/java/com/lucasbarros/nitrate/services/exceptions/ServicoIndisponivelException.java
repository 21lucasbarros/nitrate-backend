package com.lucasbarros.nitrate.services.exceptions;

/** um serviço de fora (o TMDB) não pode ser usado agora; 503 com Retry-After */
public class ServicoIndisponivelException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ServicoIndisponivelException(String msg) {
        super(msg);
    }
}
