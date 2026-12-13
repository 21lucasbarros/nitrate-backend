package com.lucasbarros.nitrate.dto;

import java.util.List;

/** POST /users/me/notifications/dismiss e /restore: as notificações que saem do sino (ou voltam, no Desfazer). */
public record NotificationIdsDTO(List<Long> ids) {
}
