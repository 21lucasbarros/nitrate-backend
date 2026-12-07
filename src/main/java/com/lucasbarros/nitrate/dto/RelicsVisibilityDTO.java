package com.lucasbarros.nitrate.dto;

/** PUT /users/me/achievements/relics: tirar todas as relíquias (conquistas de franquia) do perfil ou mostrar de novo */
public record RelicsVisibilityDTO(boolean hidden) {
}
