package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieImagesDTO;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class CenaDeFundoTest {

    private static TmdbMovieImagesDTO.Image imagem(String caminho, int largura, double nota, int votos, String idioma) {
        TmdbMovieImagesDTO.Image imagem = new TmdbMovieImagesDTO.Image();
        imagem.setFilePath(caminho);
        imagem.setWidth(largura);
        imagem.setHeight(largura * 9 / 16);
        imagem.setVoteAverage(nota);
        imagem.setVoteCount(votos);
        imagem.setLanguage(idioma);
        return imagem;
    }

    private static TmdbMovieImagesDTO imagens(TmdbMovieImagesDTO.Image... lista) {
        TmdbMovieImagesDTO dto = new TmdbMovieImagesDTO();
        dto.setBackdrops(new ArrayList<>(List.of(lista)));
        return dto;
    }

    private static Function<String, OptionalLong> tamanhos(Map<String, Long> bytes) {
        return caminho -> bytes.containsKey(caminho) ? OptionalLong.of(bytes.get(caminho)) : OptionalLong.empty();
    }

    @Test
    void principalNitidaFica() {
        // Me Chame Pelo Seu Nome: 3840x2160 em 895 KB
        TmdbMovieImagesDTO cenas = imagens(imagem("/janela.jpg", 3840, 5.9, 11, null), imagem("/trilha.jpg", 2000, 5.8, 21, null));
        assertEquals(Optional.of("/janela.jpg"),
                CenaDeFundo.escolher(cenas, "/janela.jpg", tamanhos(Map.of("/janela.jpg", 895_000L, "/trilha.jpg", 880_000L))));
    }

    @Test
    void principalAmpliadaDaLugarAMaisVotadaNitidaEConhecida() {
        // Clube da Luta: a principal é uma cópia ampliada; a arte de fã em 4K tem poucos votos; a de 1422px é pequena
        TmdbMovieImagesDTO cenas = imagens(
                imagem("/borrada.jpg", 2560, 5.9, 35, null),
                imagem("/arte-de-fa.jpg", 3840, 5.7, 11, null),
                imagem("/pequena.jpg", 1422, 5.5, 38, null),
                imagem("/comprimida.jpg", 1920, 5.3, 20, null),
                imagem("/porao.jpg", 2559, 5.1, 35, null));
        Map<String, Long> bytes = Map.of("/borrada.jpg", 246_000L, "/arte-de-fa.jpg", 2_675_000L, "/pequena.jpg", 165_000L,
                "/comprimida.jpg", 204_000L, "/porao.jpg", 581_000L);
        assertEquals(Optional.of("/porao.jpg"), CenaDeFundo.escolher(cenas, "/borrada.jpg", tamanhos(bytes)));
    }

    @Test
    void semSubstitutaBoaFicaAPrincipal() {
        TmdbMovieImagesDTO cenas = imagens(imagem("/borrada.jpg", 3840, 5.0, 5, null), imagem("/outra.jpg", 1920, 4.0, 3, null));
        assertEquals(Optional.of("/borrada.jpg"),
                CenaDeFundo.escolher(cenas, "/borrada.jpg", tamanhos(Map.of("/borrada.jpg", 400_000L, "/outra.jpg", 500_000L))));
    }

    @Test
    void semSaberOTamanhoFicaAPrincipal() {
        TmdbMovieImagesDTO cenas = imagens(imagem("/principal.jpg", 2560, 5.9, 35, null), imagem("/outra.jpg", 3840, 5.0, 40, null));
        assertEquals(Optional.of("/principal.jpg"), CenaDeFundo.escolher(cenas, "/principal.jpg", tamanhos(Map.of())));
    }

    @Test
    void substitutaComTextoNaoEntra() {
        TmdbMovieImagesDTO cenas = imagens(imagem("/borrada.jpg", 2560, 5.9, 35, null), imagem("/com-titulo.jpg", 3840, 5.8, 40, "en"));
        assertEquals(Optional.of("/borrada.jpg"), CenaDeFundo.escolher(cenas, "/borrada.jpg",
                tamanhos(Map.of("/borrada.jpg", 246_000L, "/com-titulo.jpg", 2_000_000L))));
    }
}
