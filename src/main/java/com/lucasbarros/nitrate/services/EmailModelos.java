package com.lucasbarros.nitrate.services;

import org.springframework.web.util.HtmlUtils;

import java.util.Locale;

/**
 * O HTML dos e-mails, com a cara do Nitrate. Nenhum e-mail leva o nome da pessoa: o nome é texto
 * livre do cadastro, e "Ana, clique aqui: golpe.com" no lugar dele viraria phishing assinado por nós.
 * Todo texto variável passa por HtmlUtils.htmlEscape.
 */
final class EmailModelos {

    private EmailModelos() {
    }

    /** `paragrafos` e `rodape` já em HTML (escapado por quem chama); `botao` e `link` podem ser nulos */
    static String html(String[] paragrafos, String botao, String link, String rodape) {
        StringBuilder corpo = new StringBuilder();
        corpo.append("<div style=\"font-family: -apple-system, Segoe UI, Roboto, Helvetica, Arial, sans-serif; max-width: 480px; margin: 0 auto; padding: 32px 24px; color: #1a1b1e;\">\n");
        corpo.append("  <p style=\"font-size: 20px; font-weight: 700; letter-spacing: -0.5px; text-transform: uppercase; margin: 0 0 24px;\">Nitrate<span style=\"color: #FF7A33;\">.</span></p>\n");
        corpo.append("  <p style=\"font-size: 16px; line-height: 1.6;\">Olá!</p>\n");
        for (String paragrafo : paragrafos) {
            corpo.append("  <p style=\"font-size: 16px; line-height: 1.6;\">").append(paragrafo).append("</p>\n");
        }
        if (botao != null && link != null) {
            String linkSeguro = HtmlUtils.htmlEscape(link);
            corpo.append("  <p style=\"margin: 32px 0;\"><a href=\"").append(linkSeguro)
                    .append("\" style=\"background: #FF6A1C; color: #141517; text-decoration: none; font-weight: 600; padding: 14px 28px; border-radius: 999px; display: inline-block;\">")
                    .append(HtmlUtils.htmlEscape(botao)).append("</a></p>\n");
            corpo.append("  <p style=\"font-size: 14px; line-height: 1.6; color: #6b6f76;\">Se o botão não funcionar, copie e cole este endereço no navegador:<br><a href=\"")
                    .append(linkSeguro).append("\" style=\"color: #3b6fd8; word-break: break-all;\">").append(linkSeguro).append("</a></p>\n");
        }
        if (rodape != null) {
            corpo.append("  <p style=\"font-size: 14px; line-height: 1.6; color: #6b6f76;\">").append(rodape).append("</p>\n");
        }
        corpo.append("</div>\n");
        return corpo.toString();
    }

    /** "ana.silva@gmail.com" vira "a***@g***.com": o bastante para a dona reconhecer, sem entregar o endereço */
    static String mascarar(String email) {
        if (email == null) return "";
        int arroba = email.lastIndexOf('@');
        if (arroba <= 0 || arroba == email.length() - 1) return "***";
        String local = email.substring(0, arroba);
        String dominio = email.substring(arroba + 1).toLowerCase(Locale.ROOT);
        int ponto = dominio.lastIndexOf('.');
        String sufixo = ponto > 0 ? dominio.substring(ponto) : "";
        return local.charAt(0) + "***@" + dominio.charAt(0) + "***" + sufixo;
    }
}
