package com.lucasbarros.nitrate.services.exceptions;

/**
 * Dado inválido enviado por quem chamou a API, com uma mensagem feita para ser mostrada a ela
 * (o ResourceExceptionHandler devolve a mensagem no 400). Uma IllegalArgumentException qualquer,
 * que pode vir de dentro de uma biblioteca, responde 400 com uma mensagem genérica.
 * Estende IllegalArgumentException para os `catch` que já existiam continuarem valendo.
 */
public class ValidacaoException extends IllegalArgumentException {
    private static final long serialVersionUID = 1L;

    public ValidacaoException(String msg) {
        super(msg);
    }
}
