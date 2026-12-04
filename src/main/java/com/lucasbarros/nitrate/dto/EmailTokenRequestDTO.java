package com.lucasbarros.nitrate.dto;

/** POST /auth/verify-email e /auth/confirm-email-change: o token do link enviado por e-mail */
public class EmailTokenRequestDTO {
    private String token;

    public String getToken() { return token; }
    public void setToken(String token) { this.token = token; }
}
