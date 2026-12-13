package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.NotificationDTO;
import com.lucasbarros.nitrate.entities.Notification;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserAchievement;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class NotificationService {

    private static final int LISTA_MAX = 30;
    // o sino mostra no máximo LISTA_MAX; folga para um Limpar repetido sem recarregar
    private static final int IDS_MAX = 100;

    @Autowired private NotificationRepository notificationRepository;
    @Autowired private AchievementService achievementService;

    @Transactional(readOnly = true)
    public List<NotificationDTO> listar(User user) {
        List<Notification> avisos = notificationRepository.findByUserAndDismissedAtIsNullOrderByCreatedAtDescIdDesc(user, PageRequest.of(0, LISTA_MAX));
        // nas conquistas, o endereço da pessoa ou da franquia
        List<UserAchievement> conquistas = avisos.stream().map(Notification::getAchievement).filter(Objects::nonNull).toList();
        Map<Long, String> enderecos = conquistas.isEmpty() ? Map.of() : achievementService.enderecos(conquistas);
        return avisos.stream()
                .map(n -> new NotificationDTO(n, n.getAchievement() == null ? null : enderecos.get(n.getAchievement().getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public long naoLidas(User user) {
        return notificationRepository.countByUserAndReadAtIsNullAndDismissedAtIsNull(user);
    }

    @Transactional
    public void marcarTodasComoLidas(User user) {
        notificationRepository.marcarTodasComoLidas(user, Instant.now());
    }

    @Transactional
    public void dispensar(User user, List<Long> ids) {
        notificationRepository.dispensar(user, validarIds(ids), Instant.now());
    }

    @Transactional
    public void dispensarTodas(User user) {
        notificationRepository.dispensarTodas(user, Instant.now());
    }

    @Transactional
    public void restaurar(User user, List<Long> ids) {
        notificationRepository.restaurar(user, validarIds(ids));
    }

    private static Set<Long> validarIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) throw new ValidacaoException("Diga quais notificações.");
        Set<Long> unicos = ids.stream().filter(Objects::nonNull).collect(Collectors.toSet());
        if (unicos.isEmpty()) throw new ValidacaoException("Diga quais notificações.");
        if (unicos.size() > IDS_MAX) throw new ValidacaoException("No máximo " + IDS_MAX + " notificações por vez.");
        return unicos;
    }
}
