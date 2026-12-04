package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.dto.AuthResponseDTO;
import com.lucasbarros.nitrate.dto.EmailTokenRequestDTO;
import com.lucasbarros.nitrate.dto.ForgotPasswordRequestDTO;
import com.lucasbarros.nitrate.dto.LoginRequestDTO;
import com.lucasbarros.nitrate.dto.MessageDTO;
import com.lucasbarros.nitrate.dto.RegisterRequestDTO;
import com.lucasbarros.nitrate.dto.ResetPasswordRequestDTO;
import com.lucasbarros.nitrate.dto.UsernameAvailabilityDTO;
import com.lucasbarros.nitrate.security.ClientIp;
import com.lucasbarros.nitrate.security.JwtAuthenticationFilter;
import com.lucasbarros.nitrate.security.SessaoCookie;
import com.lucasbarros.nitrate.services.AuthService;
import com.lucasbarros.nitrate.services.EmailConfirmacaoService;
import com.lucasbarros.nitrate.services.PasswordResetService;
import com.lucasbarros.nitrate.services.exceptions.ForbiddenException;
import com.lucasbarros.nitrate.security.UsuarioAtual;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/auth")
public class AuthResource {

    @Autowired
    private AuthService authService;

    @Autowired
    private PasswordResetService passwordResetService;

    @Autowired
    private EmailConfirmacaoService emailConfirmacaoService;

    @Autowired
    private SessaoCookie sessaoCookie;

    @Autowired
    private ClientIp clientIp;

    /**
     * Sempre 202 com a mesma mensagem, tenha o e-mail conta ou não (só o @ em uso responde 409).
     * A conta só entra depois de abrir o link de confirmação.
     */
    @PostMapping("/register")
    public ResponseEntity<MessageDTO> registrar(@RequestBody RegisterRequestDTO request) {
        authService.registrar(request);
        return ResponseEntity.status(HttpStatus.ACCEPTED)
                .body(new MessageDTO("Enviamos um link de confirmação para o seu e-mail."));
    }

    @PostMapping("/login")
    public AuthResponseDTO login(@RequestBody LoginRequestDTO request, HttpServletRequest http, HttpServletResponse resposta) {
        return entrar(authService.login(request, clientIp.de(http)), http, resposta);
    }

    /** abre o link de confirmação do cadastro: confirma o e-mail e já entra, como o login */
    @PostMapping("/verify-email")
    public AuthResponseDTO confirmarEmail(@RequestBody EmailTokenRequestDTO request, HttpServletRequest http,
                                          HttpServletResponse resposta) {
        return entrar(emailConfirmacaoService.confirmarCadastro(request.getToken()), http, resposta);
    }

    /** sempre 204: não diz se o e-mail tem conta, nem se ela já foi confirmada */
    @PostMapping("/resend-verification")
    public ResponseEntity<Void> reenviarConfirmacao(@RequestBody ForgotPasswordRequestDTO request) {
        emailConfirmacaoService.reenviar(request.getEmail());
        return ResponseEntity.noContent().build();
    }

    /** abre o link da troca de e-mail: o endereço novo passa a valer e as sessões são encerradas */
    @PostMapping("/confirm-email-change")
    public ResponseEntity<Void> confirmarTrocaDeEmail(@RequestBody EmailTokenRequestDTO request) {
        emailConfirmacaoService.confirmarTroca(request.getToken());
        return ResponseEntity.noContent().build();
    }

    /**
     * Encerra o token desta requisição (do header Authorization ou do cookie) e apaga o cookie;
     * sempre 204, mesmo sem token ou com um já vencido.
     */
    @PostMapping("/logout")
    public ResponseEntity<Void> sair(HttpServletRequest http) {
        authService.sair(SessaoCookie.tokenDoHeader(http));
        authService.sair(SessaoCookie.tokenDoCookie(http));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, sessaoCookie.limpar().toString())
                .build();
    }

    /**
     * Passa uma sessão antiga do site (token guardado pelo JavaScript) para o cookie: com o token
     * no header Authorization, devolve o cookie com o mesmo token. O header de CSRF é exigido para
     * outro site não conseguir disparar isso.
     */
    @PostMapping("/session")
    public ResponseEntity<Void> migrarSessao(HttpServletRequest http) {
        if (UsuarioAtual.id() == null
                || !JwtAuthenticationFilter.ORIGEM_BEARER.equals(http.getAttribute(JwtAuthenticationFilter.ORIGEM))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!"1".equals(http.getHeader(SessaoCookie.HEADER_CSRF))) {
            throw new ForbiddenException("Requisição recusada.");
        }
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, sessaoCookie.criar(SessaoCookie.tokenDoHeader(http)).toString())
                .build();
    }

    @GetMapping("/check-username")
    public UsernameAvailabilityDTO checkUsername(@RequestParam String username) {
        return new UsernameAvailabilityDTO(authService.usernameDisponivel(username));
    }

    /** sempre 204, com ou sem conta para o e-mail (não revela quem está cadastrado) */
    @PostMapping("/forgot-password")
    public ResponseEntity<Void> esqueciSenha(@RequestBody ForgotPasswordRequestDTO request) {
        passwordResetService.solicitar(request.getEmail());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/reset-password")
    public ResponseEntity<Void> redefinirSenha(@RequestBody ResetPasswordRequestDTO request) {
        passwordResetService.redefinir(request.getToken(), request.getPassword());
        return ResponseEntity.noContent().build();
    }

    /**
     * Sessão nova: vai no cookie HttpOnly (o site) e, para o app, também no corpo. O site manda
     * X-Nitrate-Client: web e recebe o corpo sem o token, que o JavaScript não precisa ver.
     */
    private AuthResponseDTO entrar(AuthResponseDTO sessao, HttpServletRequest http, HttpServletResponse resposta) {
        resposta.addHeader(HttpHeaders.SET_COOKIE, sessaoCookie.criar(sessao.getToken()).toString());
        return SessaoCookie.clienteWeb(http) ? sessao.semToken() : sessao;
    }
}
