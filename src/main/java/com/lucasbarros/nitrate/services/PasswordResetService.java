package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.entities.PasswordResetToken;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.PasswordResetTokenRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.security.RateLimiter;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

/**
 * "Esqueci minha senha": manda por e-mail um link com um token de uso único, que vale por
 * pouco tempo, e troca a senha de quem o apresentar.
 */
@Service
public class PasswordResetService {

    private static final Duration VALIDADE = Duration.ofMinutes(30);
    // por e-mail, além do limite por IP do RateLimitFilter: ninguém lota a caixa de outra pessoa
    private static final int PEDIDOS_MAX_POR_EMAIL = 3;
    private static final Duration JANELA_PEDIDOS = Duration.ofHours(1);
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private UserRepository userRepository;
    @Autowired private PasswordResetTokenRepository tokenRepository;
    @Autowired private EmailService emailService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private RateLimiter rateLimiter;

    // endereço do front, onde fica a página /redefinir-senha
    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    /**
     * Sempre termina sem erro, exista ou não a conta: a resposta igual para todo mundo impede
     * descobrir quais e-mails estão cadastrados.
     */
    @Transactional
    public void solicitar(String emailInformado) {
        String email = emailInformado == null ? "" : emailInformado.trim().toLowerCase(Locale.ROOT);
        if (email.isEmpty() || !rateLimiter.tentar("reset-email:" + email, PEDIDOS_MAX_POR_EMAIL, JANELA_PEDIDOS)) {
            return;
        }
        Optional<User> encontrado = userRepository.findFirstByEmailIgnoreCase(email);
        // a conta das listas oficiais não tem senha que alguém possa escolher
        if (encontrado.isEmpty() || NitrateAccountService.ehConta(encontrado.get())) return;
        User user = encontrado.get();

        Instant agora = Instant.now();
        tokenRepository.deleteAllExpiredBefore(agora);
        tokenRepository.deleteAllByUser(user); // só o link mais recente vale
        String token = gerarToken();
        tokenRepository.save(new PasswordResetToken(user, hash(token), agora.plus(VALIDADE)));

        String link = frontendUrl.replaceAll("/+$", "") + "/redefinir-senha?token=" + token;
        emailService.enviarEmSegundoPlano(user.getEmail(), "Redefinir sua senha do Nitrate", html(link), texto(link));
    }

    @Transactional
    public void redefinir(String token, String novaSenha) {
        PasswordResetToken pedido = token == null || token.isBlank()
                ? null
                : tokenRepository.findByTokenHash(hash(token.trim())).orElse(null);
        Instant agora = Instant.now();
        if (pedido == null || pedido.expirado(agora) || NitrateAccountService.ehConta(pedido.getUser())) {
            throw new ValidacaoException("Este link é inválido ou expirou. Peça um novo.");
        }
        AuthService.validarSenha(novaSenha);

        User user = pedido.getUser();
        user.setPasswordHash(passwordEncoder.encode(novaSenha));
        user.setPasswordChangedAt(agora);
        user.setSessionsRevokedAt(agora); // derruba as sessões abertas
        // o link chegou ao e-mail da conta: isso também prova que o endereço é dela
        user.setEmailVerified(true);
        userRepository.save(user);
        tokenRepository.deleteAllByUser(user);
        // quem estava bloqueado por senhas erradas volta a conseguir entrar com a nova
        rateLimiter.zerarPrefixo(AuthService.chaveFalhas(user));
    }

    private static String gerarToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // todo JDK tem SHA-256
        }
    }

    private static String texto(String link) {
        return "Olá!\n\n"
                + "Recebemos um pedido para redefinir a senha da sua conta no Nitrate. "
                + "Para escolher uma nova senha, abra o link abaixo (ele vale por 30 minutos):\n\n"
                + link + "\n\n"
                + "Se não foi você, ignore este e-mail: sua senha continua a mesma.";
    }

    private static String html(String link) {
        return EmailModelos.html(new String[]{
                "Recebemos um pedido para redefinir a senha da sua conta. Clique no botão para escolher uma nova senha. O link vale por 30 minutos."
        }, "Redefinir senha", link, "Se não foi você, ignore este e-mail: sua senha continua a mesma.");
    }
}
