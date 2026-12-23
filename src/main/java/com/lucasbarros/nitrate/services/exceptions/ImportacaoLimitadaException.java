package com.lucasbarros.nitrate.services.exceptions;

/**
 * Abrir um filme ou série que ainda não está no catálogo esbarrou no limite de importações
 * (o orçamento dos visitantes sem login ou o da conta). 429 com o código IMPORTACAO_LIMITADA,
 * para a ponte no front diferenciar de outros 429.
 */
public class ImportacaoLimitadaException extends TooManyRequestsException {
    private static final long serialVersionUID = 1L;

    public ImportacaoLimitadaException(String msg) {
        super(msg);
    }
}
