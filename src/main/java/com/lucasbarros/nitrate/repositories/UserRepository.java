package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);
    boolean existsByEmail(String email);
    // e-mail sem diferenciar maiúsculas: "Ana@x.com" e "ana@x.com" são a mesma conta
    Optional<User> findFirstByEmailIgnoreCase(String email);
    boolean existsByEmailIgnoreCase(String email);
    // nome de usuário guarda as maiúsculas para exibir, mas "Ana" e "ana" são o mesmo perfil
    // (a migration V2 cria um índice único em lower(username))
    Optional<User> findFirstByUsernameIgnoreCase(String username);
    boolean existsByUsernameIgnoreCase(String username);

    // busca por @ ou nome sem acento nem caixa e com tolerância a pequenas variações (V7 e V15).
    // `termo` já chega normalizado (minúsculas, sem acento e sem pontuação, ver SocialService.pesquisarUsuarios)
    @Query(value = """
            select u.* from tb_user u
            where busca_normalizar(u.username) like '%' || :termo || '%'
               or busca_normalizar(u.name) like '%' || :termo || '%'
               or (length(:termo) >= 4 and (
                    word_similarity(:termo, busca_normalizar(u.username)) >= 0.55
                    or word_similarity(:termo, busca_normalizar(u.name)) >= 0.55
               ))
            order by
                case
                    when busca_normalizar(u.username) = :termo then 0
                    when busca_normalizar(u.username) like :termo || '%' then 1
                    when busca_normalizar(u.name) like :termo || '%' then 2
                    when busca_normalizar(u.username) like '%' || :termo || '%'
                         or busca_normalizar(u.name) like '%' || :termo || '%' then 3
                    else 4
                end,
                greatest(
                    word_similarity(:termo, busca_normalizar(u.username)),
                    word_similarity(:termo, busca_normalizar(u.name))
                ) desc,
                lower(u.username)
            limit :limite""", nativeQuery = true)
    List<User> pesquisar(@Param("termo") String termo, @Param("limite") int limite);

    // a mesma busca para quem está logado, excluindo bloqueios nos dois sentidos antes do LIMIT
    @Query(value = """
            select u.* from tb_user u
            where (busca_normalizar(u.username) like '%' || :termo || '%'
                   or busca_normalizar(u.name) like '%' || :termo || '%'
                   or (length(:termo) >= 4 and (
                        word_similarity(:termo, busca_normalizar(u.username)) >= 0.55
                        or word_similarity(:termo, busca_normalizar(u.name)) >= 0.55
                   )))
              and not exists (
                  select 1 from tb_user_block b
                  where (b.blocker_id = :quemBuscaId and b.blocked_id = u.id)
                     or (b.blocker_id = u.id and b.blocked_id = :quemBuscaId)
              )
            order by
                case
                    when busca_normalizar(u.username) = :termo then 0
                    when busca_normalizar(u.username) like :termo || '%' then 1
                    when busca_normalizar(u.name) like :termo || '%' then 2
                    when busca_normalizar(u.username) like '%' || :termo || '%'
                         or busca_normalizar(u.name) like '%' || :termo || '%' then 3
                    else 4
                end,
                greatest(
                    word_similarity(:termo, busca_normalizar(u.username)),
                    word_similarity(:termo, busca_normalizar(u.name))
                ) desc,
                lower(u.username)
            limit :limite""", nativeQuery = true)
    List<User> pesquisarSemBloqueados(@Param("termo") String termo, @Param("quemBuscaId") long quemBuscaId, @Param("limite") int limite);

    // painel de admin
    long countByCreatedAtAfter(Instant desde);
    long countByLastSeenAtAfter(Instant desde);
    List<User> findAllByOrderByCreatedAtDesc(Pageable pageable);

    // update direto, sem carregar a entidade: roda em requisições logadas (ver JwtAuthenticationFilter)
    @Modifying
    @Transactional
    @Query("update User u set u.lastSeenAt = :agora where u.id = :id")
    void marcarVisto(@Param("id") Long id, @Param("agora") Instant agora);
}
