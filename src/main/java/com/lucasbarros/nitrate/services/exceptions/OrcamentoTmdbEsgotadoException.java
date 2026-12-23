package com.lucasbarros.nitrate.services.exceptions;

/**
 * O TmdbOrcamento recusou a chamada antes de ela sair para o TMDB (continua 503, como a classe mãe).
 * Separada para quem reservou algo para a chamada saber que ela não aconteceu e devolver a reserva
 * (ver OrcamentoImportacaoAnonima).
 */
public class OrcamentoTmdbEsgotadoException extends ServicoIndisponivelException {
    private static final long serialVersionUID = 1L;

    public OrcamentoTmdbEsgotadoException(String msg) {
        super(msg);
    }
}
