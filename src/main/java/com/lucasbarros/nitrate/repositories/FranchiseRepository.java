package com.lucasbarros.nitrate.repositories;

import com.lucasbarros.nitrate.entities.Franchise;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface FranchiseRepository extends JpaRepository<Franchise, Long> {
    Optional<Franchise> findByName(String name);

    Optional<Franchise> findBySlug(String slug);

    boolean existsBySlug(String slug);

    List<Franchise> findBySlugIsNull();

    // as franquias de antes do id da coleção (V4): o FranchiseService descobre a coleção na subida
    List<Franchise> findByTmdbCollectionIdIsNull();

    @Query("select f.slug from Franchise f where f.slug is not null")
    List<String> findAllSlugs();

    // as conquistas de franquia guardam o id da coleção; daqui sai o endereço da página
    List<Franchise> findByTmdbCollectionIdIn(Collection<Long> tmdbCollectionIds);

    // pela chave: a coleção principal ou o id sintético das montadas (ver CatalogoDeFranquias)
    Optional<Franchise> findFirstByTmdbCollectionId(Long tmdbCollectionId);

    /**
     * Candidatas da busca pelo nome, sem acento nem caixa (V7): o nome contém o termo ou se parece com
     * ele (trigramas, tolera erro de digitação). Quem chama dá a nota final (ver Relevancia).
     * São poucas centenas: em vez do operador <% (limiar fixo de 0,6, que perde "jmaes bond"), a
     * semelhança é conferida linha a linha com um limiar mais tolerante.
     */
    @Query(value = """
            select f.* from tb_franchise f
            where f.slug is not null
              and (busca_normalizar(f.name) like '%' || busca_normalizar(:termo) || '%'
                   or word_similarity(busca_normalizar(:termo), busca_normalizar(f.name)) >= 0.5)
            order by word_similarity(busca_normalizar(:termo), busca_normalizar(f.name)) desc, length(f.name), f.id
            limit :limite""", nativeQuery = true)
    List<Franchise> buscarPorNome(@Param("termo") String termo, @Param("limite") int limite);
}
