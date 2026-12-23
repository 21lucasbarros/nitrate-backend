package com.lucasbarros.nitrate.resources.exceptions;

import com.lucasbarros.nitrate.services.exceptions.ConflictException;
import com.lucasbarros.nitrate.services.exceptions.EmailNaoVerificadoException;
import com.lucasbarros.nitrate.services.exceptions.ImportacaoLimitadaException;
import com.lucasbarros.nitrate.services.exceptions.ServicoIndisponivelException;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import com.lucasbarros.nitrate.services.exceptions.ForbiddenException;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.services.exceptions.TooManyRequestsException;
import com.lucasbarros.nitrate.services.exceptions.UsernameJaCadastradoException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import org.springframework.security.core.AuthenticationException;
import java.time.Instant;

@ControllerAdvice
public class ResourceExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<StandardError> resourceNotFound(ResourceNotFoundException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.NOT_FOUND.value());
        erro.setError("Recurso nåo encontrado");
        erro.setMessage(e.getMessage());
        erro.setPath(request.getRequestURI());

        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(erro);

    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<StandardError> authenticationFailed(AuthenticationException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.UNAUTHORIZED.value());
        erro.setError("Falha na autenticação");
        erro.setMessage("E-mail/usuário ou senha inválidos.");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(erro);
    }

    @ExceptionHandler(UsernameJaCadastradoException.class)
    public ResponseEntity<StandardError> usernameJaCadastrado(UsernameJaCadastradoException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.CONFLICT.value());
        erro.setError("Nome de usuário indisponível");
        erro.setMessage(e.getMessage());
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(erro);
    }

    @ExceptionHandler(ForbiddenException.class)
    public ResponseEntity<StandardError> forbidden(ForbiddenException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.FORBIDDEN.value());
        erro.setError("Acesso negado");
        erro.setMessage(e.getMessage());
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(erro);
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<StandardError> conflict(ConflictException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.CONFLICT.value());
        erro.setError("Conflito");
        erro.setMessage(e.getMessage());
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(erro);
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<StandardError> tooManyRequests(TooManyRequestsException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        erro.setError("Muitas tentativas");
        erro.setMessage(e.getMessage());
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(erro);
    }

    // a ponte do front mostra "entre na sua conta" (sem login) ou "tente mais tarde", e não um erro genérico
    @ExceptionHandler(ImportacaoLimitadaException.class)
    public ResponseEntity<StandardError> importacaoLimitada(ImportacaoLimitadaException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        erro.setError("Muitas importações");
        erro.setMessage(e.getMessage());
        erro.setCode("IMPORTACAO_LIMITADA");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(erro);
    }

    @ExceptionHandler(HttpClientErrorException.NotFound.class)
    public ResponseEntity<StandardError> tmdbNotFound(HttpClientErrorException.NotFound e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.NOT_FOUND.value());
        erro.setError("Recurso não encontrado");
        erro.setMessage("Filme não encontrado no TMDB.");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(erro);
    }

    @ExceptionHandler(RestClientException.class)
    public ResponseEntity<StandardError> tmdbIndisponivel(RestClientException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.BAD_GATEWAY.value());
        erro.setError("Falha ao consultar o TMDB");
        erro.setMessage("Não foi possível consultar o TMDB agora. Tente novamente.");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(erro);
    }

    // mensagens escritas para quem usa o site (regras de negócio)
    @ExceptionHandler(ValidacaoException.class)
    public ResponseEntity<StandardError> validacaoInvalida(ValidacaoException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.BAD_REQUEST.value());
        erro.setError("Dados inválidos");
        erro.setMessage(e.getMessage());
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(erro);
    }

    // qualquer outra IllegalArgumentException pode vir de dentro de uma biblioteca, com detalhes
    // internos na mensagem: continua 400, mas com uma mensagem genérica
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<StandardError> argumentoInvalido(IllegalArgumentException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.BAD_REQUEST.value());
        erro.setError("Dados inválidos");
        erro.setMessage("Os dados enviados são inválidos.");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(erro);
    }

    // restrição do banco (único, chave estrangeira): quase sempre duas requisições ao mesmo tempo.
    // A mensagem do banco tem nomes de tabela e valores, então não vai na resposta
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<StandardError> integridade(DataIntegrityViolationException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.CONFLICT.value());
        erro.setError("Conflito");
        erro.setMessage("Não foi possível salvar: os dados mudaram ao mesmo tempo. Tente de novo.");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(erro);
    }

    @ExceptionHandler(EmailNaoVerificadoException.class)
    public ResponseEntity<StandardError> emailNaoVerificado(EmailNaoVerificadoException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.FORBIDDEN.value());
        erro.setError("E-mail não confirmado");
        erro.setMessage(e.getMessage());
        erro.setCode("EMAIL_NOT_VERIFIED");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(erro);
    }

    @ExceptionHandler(ServicoIndisponivelException.class)
    public ResponseEntity<StandardError> servicoIndisponivel(ServicoIndisponivelException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        erro.setError("Serviço indisponível");
        erro.setMessage(e.getMessage());
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).header("Retry-After", "30").body(erro);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<StandardError> arquivoGrandeDemais(MaxUploadSizeExceededException e, HttpServletRequest request) {
        StandardError erro = new StandardError();
        erro.setTimestamp(Instant.now());
        erro.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
        erro.setError("Arquivo grande demais");
        erro.setMessage("A imagem pode ter até 5 MB.");
        erro.setPath(request.getRequestURI());
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(erro);
    }
}
