package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.UserSummaryDTO;
import com.lucasbarros.nitrate.entities.Notification;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserBlock;
import com.lucasbarros.nitrate.repositories.FollowRepository;
import com.lucasbarros.nitrate.repositories.NotificationRepository;
import com.lucasbarros.nitrate.repositories.UserBlockRepository;
import com.lucasbarros.nitrate.repositories.UserRepository;
import com.lucasbarros.nitrate.services.exceptions.ForbiddenException;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import com.lucasbarros.nitrate.services.exceptions.ValidacaoException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Bloquear perfis. Vale para os dois lados: quem bloqueou e quem foi bloqueado deixam de se seguir,
 * não conseguem seguir, curtir ou comentar o conteúdo um do outro, e as reviews, listas e
 * comentários de um somem para o outro. Quem foi bloqueado não é avisado.
 */
@Service
public class BlockService {

    @Autowired private UserBlockRepository userBlockRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private FollowRepository followRepository;
    @Autowired private NotificationRepository notificationRepository;

    // idempotente: bloquear de novo não faz nada
    @Transactional
    public void bloquear(User eu, String username) {
        User alvo = buscarPorUsername(username);
        if (alvo.getId().equals(eu.getId())) {
            throw new ValidacaoException("Você não pode bloquear a si mesmo.");
        }
        if (userBlockRepository.existsByBlockerAndBlocked(eu, alvo)) return;
        User euSalvo = userRepository.getReferenceById(eu.getId());
        userBlockRepository.save(new UserBlock(euSalvo, alvo));
        // os dois deixam de se seguir, e os avisos de "começou a seguir" somem do sino
        followRepository.findByFollowerAndFollowed(euSalvo, alvo).ifPresent(followRepository::delete);
        followRepository.findByFollowerAndFollowed(alvo, euSalvo).ifPresent(followRepository::delete);
        notificationRepository.deleteByUserAndActorAndType(alvo, euSalvo, Notification.Type.FOLLOW);
        notificationRepository.deleteByUserAndActorAndType(euSalvo, alvo, Notification.Type.FOLLOW);
    }

    @Transactional
    public void desbloquear(User eu, String username) {
        User alvo = buscarPorUsername(username);
        userBlockRepository.findByBlockerAndBlocked(eu, alvo).ifPresent(userBlockRepository::delete);
    }

    /** quem eu bloqueei, do mais recente para o mais antigo (tela de configurações) */
    @Transactional(readOnly = true)
    public List<UserSummaryDTO> bloqueados(User eu) {
        return userBlockRepository.findByBlockerOrderByCreatedAtDesc(eu).stream()
                .map(b -> new UserSummaryDTO(b.getBlocked()))
                .toList();
    }

    @Transactional(readOnly = true)
    public boolean bloqueou(User eu, User alvo) {
        return userBlockRepository.existsByBlockerAndBlocked(eu, alvo);
    }

    /** um dos dois bloqueou o outro */
    @Transactional(readOnly = true)
    public boolean entre(User a, User b) {
        if (a == null || b == null || a.getId().equals(b.getId())) return false;
        return userBlockRepository.existsEntre(a, b);
    }

    /** para curtir, comentar e seguir: recusa se um dos dois bloqueou o outro */
    public void exigirSemBloqueio(User eu, User dono, String mensagem) {
        if (entre(eu, dono)) throw new ForbiddenException(mensagem);
    }

    /** @ (em minúsculas) de quem bloqueou `quemVe` ou foi bloqueado por ele; vazio para visitantes */
    @Transactional(readOnly = true)
    public Set<String> ocultos(User quemVe) {
        if (quemVe == null) return Set.of();
        Set<String> usernames = new HashSet<>(userBlockRepository.usernamesBloqueadosPor(quemVe));
        usernames.addAll(userBlockRepository.usernamesQueBloquearam(quemVe));
        return usernames;
    }

    /** tira da lista o que é de quem está bloqueado (para um lado ou para o outro) com `quemVe` */
    public <T> List<T> filtrar(List<T> itens, User quemVe, Function<T, String> usernameDoAutor) {
        if (quemVe == null || itens.isEmpty()) return itens;
        Set<String> ocultos = ocultos(quemVe);
        if (ocultos.isEmpty()) return itens;
        return itens.stream()
                .filter(item -> !ocultos.contains(usernameDoAutor.apply(item).toLowerCase(Locale.ROOT)))
                .toList();
    }

    private User buscarPorUsername(String username) {
        return userRepository.findFirstByUsernameIgnoreCase(username.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Usuário não encontrado: " + username));
    }
}
