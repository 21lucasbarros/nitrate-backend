package com.lucasbarros.nitrate.trakt;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Credenciais do app Trakt (developer.trakt.tv). O client-id é público e vai no header
 * trakt-api-key; o Client Secret não é usado para ler as notas do Rotten Tomatoes.
 */
@Component
@ConfigurationProperties(prefix = "trakt")
public class TraktProperties {
    private String clientId;
    private String baseURL = "https://api.trakt.tv";

    /** sem o client-id configurado, a integração fica desligada (páginas sem nota) */
    public boolean configurado() {
        return clientId != null && !clientId.isBlank();
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getBaseURL() {
        return baseURL;
    }

    public void setBaseURL(String baseURL) {
        this.baseURL = baseURL;
    }
}
