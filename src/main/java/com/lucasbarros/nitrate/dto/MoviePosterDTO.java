package com.lucasbarros.nitrate.dto;

/** o pôster do filme no perfil da pessoa: `custom` = escolhido por ela, e não o do filme */
public record MoviePosterDTO(Long movieId, String posterPath, boolean custom) {}
