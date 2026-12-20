package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieImagesDTO;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

/**
 * A cena de fundo de um filme quando ninguém escolheu: a principal do TMDB (a mesma da página do filme),
 * a não ser que ela seja uma imagem pequena ampliada. O TMDB aceita envios de qualquer resolução e
 * alguns são cópias de DVD esticadas para 2560px: o tamanho em pixels engana, mas o arquivo denuncia
 * (a principal do Clube da Luta tem 2560x1440 em 246 KB). Nesse caso entra a mais votada que seja
 * grande, nítida e com votos suficientes para não ser arte de fã (que costuma ter poucos).
 */
final class CenaDeFundo {

    // bytes por pixel no original: abaixo disso é uma cópia ampliada e borrada
    static final double AMPLIADA = 0.08;
    // a substituta precisa ser claramente nítida, larga o bastante para a tela toda e conhecida no TMDB
    static final double NITIDA = 0.12;
    static final int LARGURA_MINIMA = 1920;
    static final int VOTOS_MINIMOS = 15;
    // quantas substitutas conferir (cada uma é um HEAD no CDN do TMDB)
    static final int CANDIDATAS_MAX = 6;

    private CenaDeFundo() {}

    /**
     * `tamanho`: o tamanho do arquivo original em bytes, vazio se não deu para saber (aí a imagem
     * fica como está: na dúvida, vale a principal).
     */
    static Optional<String> escolher(TmdbMovieImagesDTO imagens, String principal, Function<String, OptionalLong> tamanho) {
        List<TmdbMovieImagesDTO.Image> cenas = imagens == null ? List.of() : imagens.getBackdrops().stream()
                .filter(i -> i.getFilePath() != null && i.getWidth() != null && i.getHeight() != null)
                .toList();
        if (principal == null) {
            return cenas.stream().filter(i -> i.getLanguage() == null).findFirst().map(TmdbMovieImagesDTO.Image::getFilePath);
        }

        Optional<TmdbMovieImagesDTO.Image> dados = cenas.stream().filter(i -> principal.equals(i.getFilePath())).findFirst();
        if (dados.isEmpty() || !abaixoDe(dados.get(), AMPLIADA, tamanho)) return Optional.of(principal);

        return cenas.stream()
                .filter(i -> i.getLanguage() == null && !principal.equals(i.getFilePath()))
                .filter(i -> i.getWidth() >= LARGURA_MINIMA && i.getVoteCount() >= VOTOS_MINIMOS)
                .sorted(Comparator.comparing((TmdbMovieImagesDTO.Image i) -> i.getVoteAverage() == null ? 0 : i.getVoteAverage(),
                        Comparator.reverseOrder()))
                .limit(CANDIDATAS_MAX)
                .filter(i -> !abaixoDe(i, NITIDA, tamanho) && tamanho.apply(i.getFilePath()).isPresent())
                .findFirst()
                .map(TmdbMovieImagesDTO.Image::getFilePath)
                .or(() -> Optional.of(principal));
    }

    /** o arquivo tem menos bytes por pixel que `limite`; sem saber o tamanho, não */
    private static boolean abaixoDe(TmdbMovieImagesDTO.Image imagem, double limite, Function<String, OptionalLong> tamanho) {
        OptionalLong bytes = tamanho.apply(imagem.getFilePath());
        return bytes.isPresent() && bytes.getAsLong() < limite * imagem.getWidth() * imagem.getHeight();
    }
}
