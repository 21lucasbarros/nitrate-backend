package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.NotificationDTO;
import com.lucasbarros.nitrate.entities.Notification;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Service
public class NotificationService {

    private static final int LISTA_MAX = 30;

    @Autowired private NotificationRepository notificationRepository;
    @Autowired private AchievementService achievementService;

    @Transactional(readOnly = true)
    public List<NotificationDTO> listar(User user) {
        List<Notification> avisos = notificationRepository.findByUserOrderByCreatedAtDescIdDesc(user, PageRequest.of(0, LISTA_MAX));
        // nas conquistas, o endereço da pessoa ou da franquia
        List<UserAchievement> conquistas = avisos.stream().map(Notification::getAchievement).filter(Objects::nonNull).toList();
        Map<Long, String> enderecos = conquistas.isEmpty() ? Map.of() : achievementService.enderecos(conquistas);
        return avisos.stream()
                .map(n -> new NotificationDTO(n, n.getAchievement() == null ? null : enderecos.get(n.getAchievement().getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public long naoLidas(User user) {
        return notificationRepository.countByUserAndReadAtIsNull(user);
    }

    @Transactional
    public void marcarTodasComoLidas(User user) {
        notificationRepository.marcarTodasComoLidas(user, Instant.now());
    }
}
