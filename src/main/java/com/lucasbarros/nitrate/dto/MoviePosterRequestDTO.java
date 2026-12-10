package com.lucasbarros.nitrate.dto;

/** um dos pôsteres de GET /movies/{id}/posters; nulo ou "" = volta ao pôster do filme */
public record MoviePosterRequestDTO(String posterPath) {}
