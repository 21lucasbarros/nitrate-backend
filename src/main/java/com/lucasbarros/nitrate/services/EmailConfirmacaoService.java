package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.AuthResponseDTO;
import com.lucasbarros.nitrate.entities.EmailToken;
import com.lucasbarros.nitrate.entities.EmailToken.Purpose;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.repositories.EmailTokenRepository;
import com.lucasbarros.nitrate.repositories.PasswordResetTokenRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.security.JwtService;
import com.lucasbarros.nitrate.security.RateLimiter;
import com.lucasbarros.nitrate.services.exceptions.ConflictException;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Locale;

/**
 * Confirmação de e-mail por link: no cadastro (a conta só entra depois de abrir o link mandado ao
 * endereço) e na troca de e-mail (o endereço novo só passa a valer quando o link mandado a ele for
 * aberto). Os tokens seguem o padrão da redefinição de senha: 32 bytes aleatórios no link, só o
 * SHA-256 no banco, uso único, e um link novo invalida os anteriores do mesmo tipo.
 */
@Service
public class EmailConfirmacaoService {

    static final Duration VALIDADE_CADASTRO = Duration.ofHours(24);
    static final Duration VALIDADE_TROCA = Duration.ofHours(1);
    // por endereço, além do limite por IP do RateLimitFilter: ninguém lota a caixa de outra pessoa
    private static final int ENVIOS_MAX_POR_EMAIL = 3;
    private static final Duration JANELA_ENVIOS = Duration.ofHours(1);
    private static final SecureRandom RANDOM = new SecureRandom();

    @Autowired private UserRepository userRepository;
    @Autowired private EmailTokenRepository tokenRepository;
    @Autowired private PasswordResetTokenRepository passwordResetTokenRepository;
    @Autowired private EmailService emailService;
    @Autowired private JwtService jwtService;
    @Autowired private RateLimiter rateLimiter;

    // endereço do front, onde fica a página /confirmar-email
    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    /** link de confirmação para uma conta nova (ou que pediu de novo); os anteriores deixam de valer */
    @Transactional
    public void enviarConfirmacaoDeCadastro(User user) {
        if (!podeEnviarPara(user.getEmail())) return;
        String token = novoToken(user, Purpose.VERIFY, null, VALIDADE_CADASTRO);
        String link = base() + "/confirmar-email?token=" + token;
        emailService.enviarEmSegundoPlano(user.getEmail(), "Confirme seu e-mail no Nitrate",
                EmailModelos.html(new String[]{
                        "Falta pouco para a sua conta no Nitrate ficar pronta. Clique no botão para confirmar este e-mail. O link vale por 24 horas."
                }, "Confirmar e-mail", link, "Se não foi você que criou a conta, ignore este e-mail: sem a confirmação, ninguém entra nela."),
                "Olá!\n\n"
                        + "Falta pouco para a sua conta no Nitrate ficar pronta. Para confirmar este e-mail, abra o link abaixo (ele vale por 24 horas):\n\n"
                        + link + "\n\n"
                        + "Se não foi você que criou a conta, ignore este e-mail: sem a confirmação, ninguém entra nela.");
    }

    /**
     * Alguém tentou se cadastrar com um e-mail que já tem conta. Quem pediu recebe a mesma resposta
     * de um cadastro novo (não dá para descobrir quem está cadastrado); a dona do endereço recebe
     * este aviso, com o caminho para recuperar a senha se foi ela.
     */
    public void avisarCadastroExistente(String email) {
        if (!podeEnviarPara(email)) return;
        emailService.enviarEmSegundoPlano(email, "Você já tem uma conta no Nitrate",
                EmailModelos.html(new String[]{
                        "Alguém tentou criar uma conta no Nitrate com este e-mail, mas já existe uma conta com este endereço.",
                        "Se foi você e não lembra a senha, use <strong>Esqueci minha senha</strong> na tela de entrar."
                }, null, null, "Se não foi você, ignore este e-mail: nada mudou na sua conta."),
                "Olá!\n\n"
                        + "Alguém tentou criar uma conta no Nitrate com este e-mail, mas já existe uma conta com este endereço.\n\n"
                        + "Se foi você e não lembra a senha, use \"Esqueci minha senha\" na tela de entrar.\n\n"
                        + "Se não foi você, ignore este e-mail: nada mudou na sua conta.");
    }

    /** "reenviar confirmação": só faz algo para uma conta que ainda não confirmou (a resposta é sempre a mesma) */
    @Transactional
    public void reenviar(String emailInformado) {
        String email = emailInformado == null ? "" : emailInformado.trim().toLowerCase(Locale.ROOT);
        if (email.isEmpty() || email.length() > AuthService.EMAIL_MAX) return;
        userRepository.findFirstByEmailIgnoreCase(email)
                .filter(u -> !u.isEmailVerified() && !NitrateAccountService.ehConta(u))
                .ifPresent(this::enviarConfirmacaoDeCadastro);
    }

    /** abre o link do cadastro: a conta fica confirmada e já entra (devolve a sessão, como o login) */
    @Transactional
    public AuthResponseDTO confirmarCadastro(String token) {
        EmailToken pedido = valido(token, Purpose.VERIFY);
        User user = pedido.getUser();
        user.setEmailVerified(true);
        userRepository.save(user);
        tokenRepository.deleteAllByUserAndPurpose(user, Purpose.VERIFY);
        return new AuthResponseDTO(jwtService.gerarToken(user), user.getName(), user.getUsername(), user.getEmail());
    }

    /**
     * Pede a troca para `novo` (já validado e livre): manda o link ao endereço novo e avisa o atual,
     * sem mostrar o novo por inteiro. O e-mail da conta só muda quando o link for aberto.
     */
    @Transactional
    public void solicitarTroca(User user, String novo) {
        String token = novoToken(user, Purpose.CHANGE, novo, VALIDADE_TROCA);
        String link = base() + "/confirmar-email?token=" + token + "&troca=1";
        emailService.enviarEmSegundoPlano(novo, "Confirme seu novo e-mail no Nitrate",
                EmailModelos.html(new String[]{
                        "Recebemos um pedido para usar este endereço na sua conta do Nitrate. Clique no botão para confirmar. O link vale por 1 hora."
                }, "Confirmar novo e-mail", link, "Se não foi você, ignore este e-mail: o endereço não será usado."),
                "Olá!\n\n"
                        + "Recebemos um pedido para usar este endereço na sua conta do Nitrate. Para confirmar, abra o link abaixo (ele vale por 1 hora):\n\n"
                        + link + "\n\n"
                        + "Se não foi você, ignore este e-mail: o endereço não será usado.");

        String mascarado = EmailModelos.mascarar(novo);
        emailService.enviarEmSegundoPlano(user.getEmail(), "Pedido de troca do e-mail da sua conta no Nitrate",
                EmailModelos.html(new String[]{
                        "Alguém com acesso à sua conta pediu para trocar o e-mail dela para <strong>" + HtmlUtils.htmlEscape(mascarado)
                                + "</strong>. A troca só acontece se o link enviado ao endereço novo for aberto."
                }, null, null, "Se não foi você, troque a sua senha agora (ou use <strong>Esqueci minha senha</strong> na tela de entrar)."),
                "Olá!\n\n"
                        + "Alguém com acesso à sua conta pediu para trocar o e-mail dela para " + mascarado
                        + ". A troca só acontece se o link enviado ao endereço novo for aberto.\n\n"
                        + "Se não foi você, troque a sua senha agora (ou use \"Esqueci minha senha\" na tela de entrar).");
    }

    /**
     * Abre o link da troca: o endereço novo passa a valer (já confirmado, porque o link chegou nele),
     * os links pendentes deixam de valer e todas as sessões são encerradas. O endereço antigo é avisado.
     */
    @Transactional
    public void confirmarTroca(String token) {
        EmailToken pedido = valido(token, Purpose.CHANGE);
        User user = pedido.getUser();
        String novo = pedido.getNewEmail().toLowerCase(Locale.ROOT);
        // alguém pode ter se cadastrado com o endereço depois do pedido
        if (NitrateAccountService.EMAIL.equals(novo)
                || userRepository.findFirstByEmailIgnoreCase(novo).filter(u -> !u.getId().equals(user.getId())).isPresent()) {
            tokenRepository.delete(pedido);
            throw new ConflictException("Este e-mail passou a ser usado por outra conta. Peça a troca para outro endereço.");
        }

        String antigo = user.getEmail();
        Instant agora = Instant.now();
        user.setEmail(novo);
        user.setEmailVerified(true);
        user.setSessionsRevokedAt(agora); // encerra as sessões abertas, inclusive a de quem pediu
        userRepository.saveAndFlush(user);
        tokenRepository.deleteAllByUser(user);
        passwordResetTokenRepository.deleteAllByUser(user); // um link de redefinição enviado ao endereço antigo não vale mais

        emailService.enviarEmSegundoPlano(antigo, "O e-mail da sua conta no Nitrate foi alterado",
                EmailModelos.html(new String[]{
                        "O e-mail da sua conta acabou de ser trocado para <strong>" + HtmlUtils.htmlEscape(EmailModelos.mascarar(novo))
                                + "</strong>, e as sessões abertas foram encerradas."
                }, null, null, "Se não foi você, fale com a gente o quanto antes para recuperarmos a sua conta."),
                "Olá!\n\n"
                        + "O e-mail da sua conta no Nitrate acabou de ser trocado para " + EmailModelos.mascarar(novo)
                        + ", e as sessões abertas foram encerradas.\n\n"
                        + "Se não foi você, fale com a gente o quanto antes para recuperarmos a sua conta.");
    }

    private EmailToken valido(String token, Purpose tipo) {
        EmailToken pedido = token == null || token.isBlank() || token.length() > 100
                ? null
                : tokenRepository.findByTokenHash(PasswordResetService.hash(token.trim())).orElse(null);
        if (pedido == null || pedido.getPurpose() != tipo || pedido.expirado(Instant.now())) {
            throw new ValidacaoException("Link inválido ou expirado");
        }
        return pedido;
    }

    private String novoToken(User user, Purpose tipo, String novoEmail, Duration validade) {
        Instant agora = Instant.now();
        tokenRepository.deleteAllExpiredBefore(agora);
        tokenRepository.deleteAllByUserAndPurpose(user, tipo); // só o link mais recente vale
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        tokenRepository.save(new EmailToken(user, tipo, PasswordResetService.hash(token), novoEmail, agora.plus(validade)));
        return token;
    }

    private boolean podeEnviarPara(String email) {
        return rateLimiter.tentar("confirmacao-email:" + email.toLowerCase(Locale.ROOT), ENVIOS_MAX_POR_EMAIL, JANELA_ENVIOS);
    }

    private String base() {
        return frontendUrl.replaceAll("/+$", "");
    }
}
