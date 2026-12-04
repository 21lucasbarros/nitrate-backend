package com.lucasbarros.nitrate.services.exceptions;

/** senha certa, mas o e-mail da conta ainda não foi confirmado: 403 com o código EMAIL_NOT_VERIFIED */
public class EmailNaoVerificadoException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public EmailNaoVerificadoException() {
        super("Confirme o seu e-mail para entrar. Enviamos o link quando você criou a conta.");
    }
}
