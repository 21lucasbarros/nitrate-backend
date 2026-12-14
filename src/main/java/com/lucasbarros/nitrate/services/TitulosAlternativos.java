package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.tmdb.TmdbClient;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTitulosDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Os títulos de cada filme e série em todas as línguas que o TMDB conhece: o original, as traduções
 * e os alternativos ("Cadena perpetua", "Les Évadés", "Die Verurteilten"…). É o que deixa a busca
 * achar um título pelo nome em qualquer idioma, não só pelo traduzido para pt-BR que mostramos.
 *
 * <p>O TMDB já procura o termo em todos esses títulos, mas a resposta da busca só traz o traduzido e o
 * original: sem os outros, não daria para saber se "Cadena perpetua" bateu de verdade com Um Sonho de
 * Liberdade (e ele ficaria no fim da lista). Pedimos os títulos só de quem precisa (ver
 * BuscaTolerante) e guardamos em memória e em tb_titulo_alternativo (V11), onde a busca local
 * também procura: cada título vai ao TMDB uma vez só. Quem o TMDB não tem (404) ou não tem nenhum
 * título lá fica marcado em tb_titulo_alternativo_ausente (V14) e também não é pedido de novo.</p>
 */
@Service
public class TitulosAlternativos {

    private static final Logger log = LoggerFactory.getLogger(TitulosAlternativos.class);

    public enum Tipo { FILME, SERIE }

    // quantos títulos de uma vez o preenchimento do catálogo lê do banco
    private static final int LOTE = 200;
    // os títulos quase não mudam; vencer só tira da memória quem não é pedido, e a volta vem do banco
    private static final Duration VALIDADE = Duration.ofDays(1);

    @Autowired private TmdbClient tmdbClient;
    @Autowired private NamedParameterJdbcTemplate jdbc;

    private final Map<String, List<String>> cache = CacheLimitado.novo(VALIDADE);

    /** os títulos que já conhecemos (memória ou banco), sem ir ao TMDB; quem não está no mapa ainda não foi pedido */
    public Map<Long, List<String>> conhecidos(Tipo tipo, Collection<Long> tmdbIds) {
        Map<Long, List<String>> titulos = new HashMap<>();
        Set<Long> faltam = new LinkedHashSet<>();
        for (Long id : tmdbIds) {
            if (id == null) continue;
            List<String> emCache = cache.get(chave(tipo, id));
            if (emCache != null) titulos.put(id, emCache);
            else faltam.add(id);
        }
        if (faltam.isEmpty()) return titulos;

        Map<Long, List<String>> doBanco = new LinkedHashMap<>();
        try {
            jdbc.query("select tmdb_id, titulo from tb_titulo_alternativo where tipo = :tipo and tmdb_id in (:ids)",
                    new MapSqlParameterSource("tipo", tipo.name()).addValue("ids", faltam),
                    (RowCallbackHandler) linha ->
                            doBanco.computeIfAbsent(linha.getLong(1), id -> new ArrayList<>()).add(linha.getString(2)));
        } catch (Exception e) {
            // sem o banco, a busca segue com o título traduzido e o original
            log.warn("Sem os títulos em outras línguas guardados: {}", e.getMessage());
            return titulos;
        }
        doBanco.forEach((id, lista) -> {
            List<String> limpos = limpar(lista);
            cache.put(chave(tipo, id), limpos);
            titulos.put(id, limpos);
        });

        // os que o TMDB não tem: conhecidos, sem títulos (não vão ao TMDB de novo)
        faltam.removeAll(doBanco.keySet());
        if (faltam.isEmpty()) return titulos;
        try {
            for (Long id : jdbc.queryForList("select tmdb_id from tb_titulo_alternativo_ausente where tipo = :tipo and tmdb_id in (:ids)",
                    new MapSqlParameterSource("tipo", tipo.name()).addValue("ids", faltam), Long.class)) {
                cache.put(chave(tipo, id), List.of());
                titulos.put(id, List.of());
            }
        } catch (Exception e) {
            log.warn("Sem a lista dos títulos ausentes no TMDB: {}", e.getMessage());
        }
        return titulos;
    }

    /**
     * Os títulos de cada um: os conhecidos e, dos outros, os do TMDB (em paralelo), que ficam
     * guardados. Um que falhe (TMDB fora, orçamento de chamadas estourado) só fica sem os títulos.
     */
    public Map<Long, List<String>> buscar(Tipo tipo, Collection<Long> tmdbIds) {
        Map<Long, List<String>> titulos = new ConcurrentHashMap<>(conhecidos(tipo, tmdbIds));
        List<Long> faltam = tmdbIds.stream().filter(id -> id != null && !titulos.containsKey(id)).distinct().toList();
        if (faltam.isEmpty()) return titulos;
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Long id : faltam) {
                executor.submit(() -> {
                    List<String> doTmdb = doTmdb(tipo, id);
                    if (doTmdb != null) titulos.put(id, doTmdb);
                });
            }
        }
        return titulos;
    }

    /** acrescenta aos resultados de uma busca os títulos deles em outras línguas */
    public <T> void completar(Tipo tipo, List<T> resultados, Function<T, Long> id, BiConsumer<T, List<String>> guardar) {
        Map<Long, List<String>> titulos = buscar(tipo, resultados.stream().map(id).toList());
        for (T resultado : resultados) {
            List<String> doResultado = titulos.get(id.apply(resultado));
            if (doResultado != null) guardar.accept(resultado, doResultado);
        }
    }

    /**
     * Pede ao TMDB os títulos dos filmes e séries do catálogo que ainda não os têm, um de cada vez
     * com uma pausa entre eles (para não gastar o orçamento de chamadas de quem está usando o site).
     * Devolve quantos preencheu.
     */
    public int preencherCatalogo(long pausaMs) throws InterruptedException {
        int preenchidos = 0;
        for (Tipo tipo : Tipo.values()) {
            String tabela = tipo == Tipo.FILME ? "tb_movie" : "tb_series";
            while (true) {
                List<Long> faltam = jdbc.queryForList("""
                                select c.tmdb_id from %s c
                                where c.tmdb_id is not null
                                  and not exists (select 1 from tb_titulo_alternativo t
                                                  where t.tipo = :tipo and t.tmdb_id = c.tmdb_id)
                                  and not exists (select 1 from tb_titulo_alternativo_ausente a
                                                  where a.tipo = :tipo and a.tmdb_id = c.tmdb_id)
                                order by c.id
                                limit :lote""".formatted(tabela),
                        new MapSqlParameterSource("tipo", tipo.name()).addValue("lote", LOTE), Long.class);
                if (faltam.isEmpty()) break;
                int falhas = 0;
                for (Long id : faltam) {
                    List<String> doTmdb = doTmdb(tipo, id);
                    if (doTmdb == null) falhas++;
                    else if (!doTmdb.isEmpty()) preenchidos++; // vazio: ausente no TMDB, já marcado
                    Thread.sleep(pausaMs);
                }
                // o lote inteiro falhou (TMDB fora do ar): tenta na próxima rodada, sem repetir os mesmos agora
                if (falhas == faltam.size()) return preenchidos;
            }
        }
        return preenchidos;
    }

    /**
     * Os títulos no TMDB, que ficam guardados. Vazio = o TMDB não tem o título (404) ou não tem nenhum
     * título dele, e fica marcado para não ser pedido de novo; nulo = falhou agora (TMDB fora, orçamento
     * de chamadas estourado) e pode ser pedido de novo depois.
     */
    private List<String> doTmdb(Tipo tipo, Long id) {
        try {
            TmdbTitulosDTO resposta = tipo == Tipo.FILME ? tmdbClient.buscarTitulosDoFilme(id) : tmdbClient.buscarTitulosDaSerie(id);
            if (resposta == null) return null;
            List<String> titulos = limpar(resposta.todos());
            if (titulos.isEmpty()) return marcarAusente(tipo, id);
            guardar(tipo, id, titulos);
            cache.put(chave(tipo, id), titulos);
            return titulos;
        } catch (HttpClientErrorException.NotFound e) {
            log.info("{} {} não existe no TMDB: os títulos em outras línguas não são mais pedidos", tipo, id);
            return marcarAusente(tipo, id);
        } catch (Exception e) {
            log.warn("Sem os títulos em outras línguas de {} {}: {}", tipo, id, e.getMessage());
            return null;
        }
    }

    private List<String> marcarAusente(Tipo tipo, Long id) {
        try {
            jdbc.update("insert into tb_titulo_alternativo_ausente (tipo, tmdb_id) values (:tipo, :id) on conflict do nothing",
                    new MapSqlParameterSource("tipo", tipo.name()).addValue("id", id));
        } catch (Exception e) {
            // sem gravar, vale só em memória: até vencer no cache ou a API reiniciar
            log.warn("Não foi possível marcar {} {} como ausente no TMDB: {}", tipo, id, e.getMessage());
        }
        cache.put(chave(tipo, id), List.of());
        return List.of();
    }

    private void guardar(Tipo tipo, Long id, List<String> titulos) {
        try {
            MapSqlParameterSource[] linhas = titulos.stream()
                    .map(titulo -> new MapSqlParameterSource("tipo", tipo.name()).addValue("id", id).addValue("titulo", titulo))
                    .toArray(MapSqlParameterSource[]::new);
            jdbc.batchUpdate("insert into tb_titulo_alternativo (tipo, tmdb_id, titulo) values (:tipo, :id, :titulo) on conflict do nothing", linhas);
        } catch (Exception e) {
            // sem gravar, os títulos valem para esta busca e ficam em memória
            log.warn("Não foi possível guardar os títulos de {} {}: {}", tipo, id, e.getMessage());
        }
    }

    /** sem vazios e sem repetir o mesmo título escrito de outro jeito ("Cadena Perpetua" e "Cadena perpetua") */
    static List<String> limpar(Collection<String> titulos) {
        Map<String, String> porNormalizado = new LinkedHashMap<>();
        for (String titulo : titulos) {
            if (titulo == null || titulo.isBlank()) continue;
            String normalizado = BuscaTolerante.normalizar(titulo);
            if (!normalizado.isEmpty()) porNormalizado.putIfAbsent(normalizado, titulo.trim());
        }
        return List.copyOf(porNormalizado.values());
    }

    private static String chave(Tipo tipo, Long id) {
        return tipo + ":" + id;
    }
}
