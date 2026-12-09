package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.FranchiseSummaryDTO;
import com.lucasbarros.nitrate.dto.GenreSearchResultDTO;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Group;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Hit;
import com.lucasbarros.nitrate.dto.GlobalSearchDTO.Type;
import com.lucasbarros.nitrate.dto.MovieSearchResultDTO;
import com.lucasbarros.nitrate.dto.PersonSummaryDTO;
import com.lucasbarros.nitrate.dto.SeriesSearchResultDTO;
import com.lucasbarros.nitrate.entities.Franchise;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.repositories.GenreRepository;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.SeriesRepository;
import com.lucasbarros.nitrate.services.exceptions.ServicoIndisponivelException;
import com.lucasbarros.nitrate.tmdb.dto.TmdbCollectionDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbMovieSummaryDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonCreditDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonDetailDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbPersonSearchResponseDTO;
import com.lucasbarros.nitrate.tmdb.dto.TmdbTvSummaryDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// busca global: as fontes (TMDB e banco) são mocks; aqui se confere a nota, as relações e os grupos
@ExtendWith(MockitoExtension.class)
class SearchServiceTest {

    @Mock private MovieService movieService;
    @Mock private SeriesService seriesService;
    @Mock private PersonService personService;
    @Mock private FranchiseService franchiseService;
    @Mock private MovieRepository movieRepository;
    @Mock private SeriesRepository seriesRepository;
    @Mock private GenreRepository genreRepository;
    @Mock private TitulosAlternativos titulosAlternativos;
    @InjectMocks private SearchService service;

    // ---------- pessoas ----------

    @Test
    void pessoaPeloNomeVemPrimeiroComOsFilmesQueDirigiu() {
        PersonSummaryDTO scorsese = pessoa(1032L, "Martin Scorsese", "Directing");
        when(personService.pesquisar("Martin Scorsese")).thenReturn(List.of(scorsese));
        // um documentário com o nome dele no título bate direto
        when(movieService.pesquisarNoTmdb("Martin Scorsese")).thenReturn(List.of(
                filmeTmdb(900L, "Martin Scorsese: Uma Vida no Cinema", null)));
        when(personService.filmografia(1032L)).thenReturn(new PersonService.Filmografia(new TmdbPersonDetailDTO(),
                List.of(credito(769L, "Os Bons Companheiros"), credito(103L, "Taxi Driver")),
                List.of(credito(500L, "Uma Atuação Qualquer"))));

        GlobalSearchDTO busca = service.pesquisar("Martin Scorsese", 6);

        assertEquals(List.of(Type.PERSON, Type.MOVIE), tipos(busca));
        Hit pessoa = busca.groups().getFirst().results().getFirst();
        assertEquals(1.0, pessoa.relevance());
        assertEquals(scorsese, pessoa.item());

        List<Hit> filmes = busca.groups().get(1).results();
        // o que bateu pelo título fica acima do que veio pela relação
        assertEquals("Martin Scorsese: Uma Vida no Cinema", titulo(filmes.get(0)));
        assertNull(filmes.get(0).related());
        assertEquals(List.of("Os Bons Companheiros", "Taxi Driver", "Uma Atuação Qualquer"),
                filmes.subList(1, 4).stream().map(SearchServiceTest::titulo).toList());
        assertEquals("DIRECTOR", filmes.get(1).related().kind());
        assertEquals("Martin Scorsese", filmes.get(1).related().name());
        assertEquals("ACTOR", filmes.get(3).related().kind());
        // nenhum relacionado passa de quem o trouxe
        filmes.subList(1, 4).forEach(f -> assertTrue(f.relevance() < pessoa.relevance()));
    }

    @Test
    void atorTrazPrimeiroOsFilmesEmQueAtuou() {
        PersonSummaryDTO connery = pessoa(738L, "Sean Connery", "Acting");
        when(personService.pesquisar("sean connery")).thenReturn(List.of(connery));
        when(personService.filmografia(738L)).thenReturn(new PersonService.Filmografia(new TmdbPersonDetailDTO(),
                List.of(credito(1L, "Um Filme que Dirigiu")),
                List.of(credito(646L, "007 Contra o Satânico Dr. No"), credito(658L, "007 Contra Goldfinger"))));

        GlobalSearchDTO busca = service.pesquisar("sean connery", 6);

        assertEquals(List.of(Type.PERSON, Type.MOVIE), tipos(busca));
        List<Hit> filmes = grupo(busca, Type.MOVIE).results();
        assertEquals("007 Contra o Satânico Dr. No", titulo(filmes.getFirst()));
        assertEquals("ACTOR", filmes.getFirst().related().kind());
        assertEquals("DIRECTOR", filmes.getLast().related().kind());
    }

    @Test
    void pessoaQueSoLembraOTermoNaoEntra() {
        when(personService.pesquisar("martin scorcese")).thenReturn(List.of(
                pessoa(1032L, "Martin Scorsese", "Directing"), pessoa(7060L, "Martin Freeman", "Acting")));

        GlobalSearchDTO busca = service.pesquisar("martin scorcese", 6);

        // o erro de digitação acha o diretor; o outro Martin fica de fora
        List<Hit> pessoas = grupo(busca, Type.PERSON).results();
        assertEquals(1, pessoas.size());
        assertEquals("Martin Scorsese", ((PersonSummaryDTO) pessoas.getFirst().item()).getName());
    }

    @Test
    void pessoaLongeDoMelhorResultadoNaoTrazFilmografia() {
        when(movieService.pesquisarNoTmdb("tom")).thenReturn(List.of(filmeTmdb(1L, "Tom", null)));
        when(personService.pesquisar("tom")).thenReturn(List.of(pessoa(31L, "Tom Hanks", "Acting")));

        service.pesquisar("tom", 6);

        // "Tom Hanks" só tem a palavra: o filme "Tom" é o resultado principal
        verify(personService, never()).filmografia(any());
    }

    // ---------- franquias ----------

    @Test
    void franquiaVemPrimeiroComFilmesESeries() {
        Franchise starWars = franquia(10L, "Star Wars: Coleção", "star-wars");
        when(franchiseService.candidatas("Star Wars")).thenReturn(List.of(starWars));
        when(franchiseService.saga(starWars)).thenReturn(new FranchiseService.Saga(starWars, new TmdbCollectionDetailDTO(),
                List.of(parte(11L, "Star Wars: Episódio IV - Uma Nova Esperança", "1977-05-25"),
                        parte(1891L, "Star Wars: Episódio V - O Império Contra-Ataca", "1980-05-20"))));
        when(franchiseService.series(starWars)).thenReturn(List.of(
                new FranchiseService.SerieDaFranquia(83867L, "Andor", "2022-09-21", "/andor.jpg")));
        when(franchiseService.resumo(starWars)).thenReturn(resumo("star-wars", "Star Wars"));

        GlobalSearchDTO busca = service.pesquisar("Star Wars", 6);

        assertEquals(Type.FRANCHISE, tipos(busca).getFirst());
        assertEquals("Star Wars", ((FranchiseSummaryDTO) grupo(busca, Type.FRANCHISE).results().getFirst().item()).name());

        List<Hit> filmes = grupo(busca, Type.MOVIE).results();
        assertEquals(2, filmes.size());
        assertEquals("FRANCHISE", filmes.getFirst().related().kind());
        assertEquals("Star Wars", filmes.getFirst().related().name());

        // Andor não tem "Star Wars" no nome: entra só pela franquia
        Hit andor = grupo(busca, Type.SERIES).results().getFirst();
        assertEquals("Andor", ((SeriesSearchResultDTO) andor.item()).name());
        assertEquals("FRANCHISE", andor.related().kind());
    }

    @Test
    void filmeQueBateDiretoFicaComANotaDoTituloENaoComADaRelacao() {
        Franchise toyStory = franquia(5L, "Toy Story: Coleção", "toy-story");
        when(franchiseService.candidatas("toy story")).thenReturn(List.of(toyStory));
        when(franchiseService.resumo(toyStory)).thenReturn(resumo("toy-story", "Toy Story"));
        when(franchiseService.saga(toyStory)).thenReturn(new FranchiseService.Saga(toyStory, new TmdbCollectionDetailDTO(),
                List.of(parte(862L, "Toy Story", "1995-11-22"), parte(863L, "Toy Story 2", "1999-11-24"))));
        when(movieService.pesquisarNoTmdb("toy story")).thenReturn(List.of(filmeTmdb(862L, "Toy Story", "Toy Story")));

        GlobalSearchDTO busca = service.pesquisar("toy story", 6);

        // empate em 1: a franquia (que reúne os filmes) vem antes do filme de mesmo nome
        assertEquals(List.of(Type.FRANCHISE, Type.MOVIE), tipos(busca));
        List<Hit> filmes = grupo(busca, Type.MOVIE).results();
        assertEquals(2, filmes.size()); // o mesmo filme pelos dois caminhos aparece uma vez
        assertEquals(1.0, filmes.getFirst().relevance());
        assertNull(filmes.getFirst().related());
        assertEquals("FRANCHISE", filmes.get(1).related().kind());
    }

    @Test
    void filmeQueBateTrazAFranquiaDele() {
        Franchise bond = franquia(7L, "James Bond: Coleção", "james-bond");
        Movie goldfinger = filmeLocal(30L, 658L, "007 Contra Goldfinger", bond);
        when(movieService.pesquisarNoTmdb("007 contra goldfinger")).thenReturn(List.of(filmeTmdb(658L, "007 Contra Goldfinger", "Goldfinger")));
        when(movieRepository.findByTmdbIdIn(any())).thenReturn(List.of(goldfinger));
        when(franchiseService.catalogada(bond)).thenReturn(true);
        when(franchiseService.resumo(bond)).thenReturn(resumo("james-bond", "James Bond"));

        GlobalSearchDTO busca = service.pesquisar("007 contra goldfinger", 6);

        assertEquals(List.of(Type.MOVIE, Type.FRANCHISE), tipos(busca));
        MovieSearchResultDTO filme = (MovieSearchResultDTO) grupo(busca, Type.MOVIE).results().getFirst().item();
        assertEquals(30L, filme.getId()); // já está no Nitrate: abre direto
        Hit franquia = grupo(busca, Type.FRANCHISE).results().getFirst();
        assertEquals("MOVIE", franquia.related().kind());
        assertEquals("007 Contra Goldfinger", franquia.related().name());
        assertTrue(franquia.relevance() < 1.0);
    }

    @Test
    void filmeNaoTrazFranquiaDesconhecida() {
        Franchise cueca = franquia(8L, "Capitão Cueca: Coleção", "capitao-cueca");
        Movie filmeCueca = filmeLocal(31L, 345939L, "As Aventuras do Capitão Cueca", cueca);
        when(movieService.pesquisarNoTmdb("as aventuras do capitao cueca"))
                .thenReturn(List.of(filmeTmdb(345939L, "As Aventuras do Capitão Cueca", "Captain Underpants")));
        when(movieRepository.findByTmdbIdIn(any())).thenReturn(List.of(filmeCueca));
        when(franchiseService.catalogada(cueca)).thenReturn(false);

        GlobalSearchDTO busca = service.pesquisar("as aventuras do capitao cueca", 6);

        assertEquals(List.of(Type.MOVIE), tipos(busca));
    }

    // ---------- filmes e séries ----------

    @Test
    void filmePeloTituloExato() {
        when(movieService.pesquisarNoTmdb("Interestelar")).thenReturn(List.of(
                filmeTmdb(1L, "Interestelar: Os Bastidores", null),
                filmeTmdb(157336L, "Interestelar", "Interstellar")));

        GlobalSearchDTO busca = service.pesquisar("Interestelar", 6);

        List<Hit> filmes = grupo(busca, Type.MOVIE).results();
        // a ordem do TMDB não manda: o título igual ao termo vem primeiro
        assertEquals("Interestelar", titulo(filmes.getFirst()));
        assertEquals(1.0, filmes.getFirst().relevance());
    }

    @Test
    void filmePeloTituloOriginal() {
        when(movieService.pesquisarNoTmdb("the godfather")).thenReturn(List.of(
                filmeTmdb(2L, "O Poderoso Chefão: Parte II", "The Godfather Part II"),
                filmeTmdb(238L, "O Poderoso Chefão", "The Godfather")));

        GlobalSearchDTO busca = service.pesquisar("the godfather", 6);

        assertEquals("O Poderoso Chefão", titulo(grupo(busca, Type.MOVIE).results().getFirst()));
    }

    @Test
    void buscaParcialDeQuemAindaEstaDigitando() {
        when(movieService.pesquisarNoTmdb("interes")).thenReturn(List.of(filmeTmdb(157336L, "Interestelar", "Interstellar")));

        Hit filme = grupo(service.pesquisar("interes", 6), Type.MOVIE).results().getFirst();

        assertEquals("Interestelar", titulo(filme));
        assertTrue(filme.relevance() >= Relevancia.PREFIXO && filme.relevance() < Relevancia.PALAVRAS);
    }

    @Test
    void erroDeDigitacaoAindaAchaOFilme() {
        // a BuscaTolerante do MovieService devolve o filme certo; a nota fica abaixo de um título exato
        when(movieService.pesquisarNoTmdb("interstelar")).thenReturn(List.of(filmeTmdb(157336L, "Interestelar", "Interstellar")));

        Hit filme = grupo(service.pesquisar("interstelar", 6), Type.MOVIE).results().getFirst();

        assertEquals("Interestelar", titulo(filme));
        assertTrue(filme.relevance() >= Relevancia.MINIMA && filme.relevance() < Relevancia.PREFIXO);
    }

    @Test
    void tituloAlternativoQueSoOTmdbConheceFicaComOPiso() {
        // o TMDB achou por um título que não vem na resposta (alternativo, em outra língua)
        when(movieService.pesquisarNoTmdb("la haine")).thenReturn(List.of(filmeTmdb(406L, "O Ódio", "Hate")));

        Hit filme = grupo(service.pesquisar("la haine", 6), Type.MOVIE).results().getFirst();

        assertEquals(SearchService.PISO_TMDB, filme.relevance());
    }

    @Test
    void seriePeloNomeVemAntesDoFilmeQueSoCitaOTitulo() {
        when(seriesService.pesquisarNoTmdb("Breaking Bad")).thenReturn(List.of(serieTmdb(1396L, "Breaking Bad")));
        when(movieService.pesquisarNoTmdb("Breaking Bad")).thenReturn(List.of(filmeTmdb(559969L, "El Camino: A Breaking Bad Movie", null)));

        GlobalSearchDTO busca = service.pesquisar("Breaking Bad", 6);

        assertEquals(List.of(Type.SERIES, Type.MOVIE), tipos(busca));
        assertTrue(busca.groups().get(0).relevance() > busca.groups().get(1).relevance());
    }

    @Test
    void tituloDoCatalogoEntraMesmoSemOTmdb() {
        Movie local = filmeLocal(9L, 157336L, "Interestelar", null);
        when(movieService.pesquisarNoTmdb("interestelar")).thenThrow(new ServicoIndisponivelException("orçamento"));
        when(movieRepository.buscarPorTitulo("interestelar", 10)).thenReturn(List.of(local));

        GlobalSearchDTO busca = service.pesquisar("interestelar", 6);

        MovieSearchResultDTO filme = (MovieSearchResultDTO) grupo(busca, Type.MOVIE).results().getFirst().item();
        assertEquals(9L, filme.getId());
        // já veio do banco: não consulta de novo
        verify(movieRepository, never()).findByTmdbIdIn(any());
    }

    // ---------- gêneros ----------

    @Test
    void generoPeloNomeSemAcento() {
        when(genreRepository.buscarPorNome("ficcao cientifica", 10)).thenReturn(List.<Object[]>of(
                new Object[]{"Ficção científica", 120L, 0L}));

        GlobalSearchDTO busca = service.pesquisar("ficcao cientifica", 6);

        assertEquals(List.of(Type.GENRE), tipos(busca));
        Hit genero = busca.groups().getFirst().results().getFirst();
        assertEquals(new GenreSearchResultDTO("Ficção científica", 120, 0), genero.item());
        assertEquals(1.0, genero.relevance());
    }

    @Test
    void generoVemAntesDoFilmeDeMesmoNome() {
        when(genreRepository.buscarPorNome("Terror", 10)).thenReturn(List.<Object[]>of(new Object[]{"Terror", 300L, 40L}));
        when(movieService.pesquisarNoTmdb("Terror")).thenReturn(List.of(filmeTmdb(1L, "Terror", null)));

        assertEquals(List.of(Type.GENRE, Type.MOVIE), tipos(service.pesquisar("Terror", 6)));
    }

    // ---------- grupos, limites e casos de borda ----------

    @Test
    void variosTiposOrdenadosPelaRelevancia() {
        when(movieService.pesquisarNoTmdb("duna")).thenReturn(List.of(filmeTmdb(438631L, "Duna", "Dune")));
        when(seriesService.pesquisarNoTmdb("duna")).thenReturn(List.of(serieTmdb(90228L, "Duna: A Profecia")));
        when(personService.pesquisar("duna")).thenReturn(List.of(pessoa(5L, "Ana Duna Silva", "Acting")));

        GlobalSearchDTO busca = service.pesquisar("duna", 6);

        // filme exato, série que começa com o termo, pessoa que só tem a palavra
        assertEquals(List.of(Type.MOVIE, Type.SERIES, Type.PERSON), tipos(busca));
        for (int i = 1; i < busca.groups().size(); i++) {
            assertTrue(busca.groups().get(i - 1).relevance() >= busca.groups().get(i).relevance());
        }
    }

    @Test
    void cadaGrupoRespeitaOLimite() {
        List<TmdbMovieSummaryDTO> muitos = new ArrayList<>();
        for (long i = 1; i <= 15; i++) muitos.add(filmeTmdb(i, "Batman " + i, null));
        when(movieService.pesquisarNoTmdb("batman")).thenReturn(muitos);

        assertEquals(4, grupo(service.pesquisar("batman", 4), Type.MOVIE).results().size());
        // acima do teto, fica no teto
        assertEquals(15, grupo(service.pesquisar("batman", 500), Type.MOVIE).results().size());
    }

    @Test
    void semResultados() {
        GlobalSearchDTO busca = service.pesquisar("xyzzy qwerty", 6);

        assertEquals("xyzzy qwerty", busca.query());
        assertTrue(busca.groups().isEmpty());
    }

    @Test
    void termoCurtoNaoBusca() {
        assertTrue(service.pesquisar(" a ", 6).groups().isEmpty());
        assertTrue(service.pesquisar(null, 6).groups().isEmpty());
        verifyNoInteractions(movieService, seriesService, personService, franchiseService, genreRepository);
    }

    @Test
    void tudoForaRespondeIndisponivelEmVezDeNadaEncontrado() {
        when(movieService.pesquisarNoTmdb(anyString())).thenThrow(new ServicoIndisponivelException("fora"));
        when(seriesService.pesquisarNoTmdb(anyString())).thenThrow(new ServicoIndisponivelException("fora"));
        when(personService.pesquisar(anyString())).thenThrow(new ServicoIndisponivelException("fora"));

        assertThrows(ServicoIndisponivelException.class, () -> service.pesquisar("interestelar", 6));
    }

    @Test
    void mesmoTermoUsaOCache() {
        when(movieService.pesquisarNoTmdb("Interestelar")).thenReturn(List.of(filmeTmdb(157336L, "Interestelar", null)));

        service.pesquisar("Interestelar", 6);
        GlobalSearchDTO deNovo = service.pesquisar("interestelar ", 6); // mesma busca normalizada

        verify(movieService, times(1)).pesquisarNoTmdb(anyString());
        assertNotNull(grupo(deNovo, Type.MOVIE));
        assertEquals("interestelar", deNovo.query());
    }

    @Test
    void buscaComFalhaNaoVaiParaOCache() {
        when(movieService.pesquisarNoTmdb("interestelar")).thenThrow(new ServicoIndisponivelException("fora"));
        when(movieRepository.buscarPorTitulo(anyString(), anyInt())).thenReturn(List.of(filmeLocal(9L, 157336L, "Interestelar", null)));

        service.pesquisar("interestelar", 6);
        service.pesquisar("interestelar", 6);

        verify(movieService, times(2)).pesquisarNoTmdb("interestelar");
    }

    // ---------- em outras línguas ----------

    @Test
    void tituloEmOutraLinguaValeComoOExibido() {
        TmdbMovieSummaryDTO sonho = filmeTmdb(278L, "Um Sonho de Liberdade", "The Shawshank Redemption");
        sonho.setOutrosTitulos(List.of("Cadena perpetua", "Les Évadés"));
        when(movieService.pesquisarNoTmdb("Cadena perpetua")).thenReturn(List.of(sonho));

        Hit hit = grupo(service.pesquisar("Cadena perpetua", 6), Type.MOVIE).results().getFirst();

        assertEquals(1.0, hit.relevance());
        MovieSearchResultDTO filme = (MovieSearchResultDTO) hit.item();
        assertEquals("Um Sonho de Liberdade", filme.getTitle());
        assertEquals("Cadena perpetua", filme.getAlsoKnownAs());
    }

    @Test
    void peloTituloOriginalDizOOriginal() {
        when(movieService.pesquisarNoTmdb("The Shawshank Redemption")).thenReturn(List.of(
                filmeTmdb(278L, "Um Sonho de Liberdade", "The Shawshank Redemption")));

        Hit hit = grupo(service.pesquisar("The Shawshank Redemption", 6), Type.MOVIE).results().getFirst();

        assertEquals(1.0, hit.relevance());
        assertEquals("The Shawshank Redemption", ((MovieSearchResultDTO) hit.item()).getAlsoKnownAs());
    }

    @Test
    void peloTituloTraduzidoNaoRepeteONome() {
        when(movieService.pesquisarNoTmdb("Um Sonho de Liberdade")).thenReturn(List.of(
                filmeTmdb(278L, "Um Sonho de Liberdade", "The Shawshank Redemption")));

        Hit hit = grupo(service.pesquisar("Um Sonho de Liberdade", 6), Type.MOVIE).results().getFirst();

        assertNull(((MovieSearchResultDTO) hit.item()).getAlsoKnownAs());
    }

    @Test
    void doCatalogoPeloTituloEmOutraLinguaSemOTmdb() {
        when(movieService.pesquisarNoTmdb("cadena perpetua")).thenThrow(new ServicoIndisponivelException("fora"));
        when(movieRepository.buscarPorTitulo(anyString(), anyInt())).thenReturn(List.of(
                filmeLocal(5L, 278L, "Um Sonho de Liberdade", null)));
        when(titulosAlternativos.conhecidos(eq(TitulosAlternativos.Tipo.FILME), any()))
                .thenReturn(Map.of(278L, List.of("The Shawshank Redemption", "Cadena perpetua")));

        GlobalSearchDTO busca = service.pesquisar("cadena perpetua", 6);

        List<Hit> filmes = grupo(busca, Type.MOVIE).results();
        assertEquals(1, filmes.size(), "o mesmo filme não se repete");
        assertEquals(1.0, filmes.getFirst().relevance());
        assertEquals(5L, ((MovieSearchResultDTO) filmes.getFirst().item()).getId());
        assertEquals("Cadena perpetua", ((MovieSearchResultDTO) filmes.getFirst().item()).getAlsoKnownAs());
    }

    @Test
    void mesmoFilmeDoTmdbEDoCatalogoApareceUmaVez() {
        TmdbMovieSummaryDTO sonho = filmeTmdb(278L, "Um Sonho de Liberdade", "The Shawshank Redemption");
        sonho.setOutrosTitulos(List.of("Cadena perpetua"));
        when(movieService.pesquisarNoTmdb("cadena perpetua")).thenReturn(List.of(sonho));
        when(movieRepository.buscarPorTitulo(anyString(), anyInt())).thenReturn(List.of(
                filmeLocal(5L, 278L, "Um Sonho de Liberdade", null)));

        List<Hit> filmes = grupo(service.pesquisar("cadena perpetua", 6), Type.MOVIE).results();

        assertEquals(1, filmes.size());
        assertEquals(5L, ((MovieSearchResultDTO) filmes.getFirst().item()).getId());
    }

    @Test
    void serieEmOutraLingua() {
        TmdbTvSummaryDTO casa = serieTmdb(71446L, "La Casa de Papel");
        casa.setOutrosTitulos(List.of("Money Heist", "Haus des Geldes"));
        when(seriesService.pesquisarNoTmdb("money heist")).thenReturn(List.of(casa));

        Hit hit = grupo(service.pesquisar("money heist", 6), Type.SERIES).results().getFirst();

        assertEquals(1.0, hit.relevance());
        assertEquals("Money Heist", ((SeriesSearchResultDTO) hit.item()).alsoKnownAs());
    }

    // ---------- montagem ----------

    private static List<Type> tipos(GlobalSearchDTO busca) {
        return busca.groups().stream().map(Group::type).toList();
    }

    private static Group grupo(GlobalSearchDTO busca, Type tipo) {
        return busca.groups().stream().filter(g -> g.type() == tipo).findFirst()
                .orElseThrow(() -> new AssertionError("sem o grupo " + tipo + ": " + tipos(busca)));
    }

    private static String titulo(Hit hit) {
        return ((MovieSearchResultDTO) hit.item()).getTitle();
    }

    private static TmdbMovieSummaryDTO filmeTmdb(long id, String titulo, String original) {
        TmdbMovieSummaryDTO f = new TmdbMovieSummaryDTO();
        f.setId(id);
        f.setTitle(titulo);
        f.setOriginalTitle(original);
        f.setReleaseDate("2014-11-06");
        return f;
    }

    private static TmdbTvSummaryDTO serieTmdb(long id, String nome) {
        TmdbTvSummaryDTO s = new TmdbTvSummaryDTO();
        s.setId(id);
        s.setName(nome);
        s.setOriginalName(nome);
        return s;
    }

    private static PersonSummaryDTO pessoa(long id, String nome, String departamento) {
        TmdbPersonSearchResponseDTO.Result r = new TmdbPersonSearchResponseDTO.Result();
        r.setId(id);
        r.setName(nome);
        r.setKnownForDepartment(departamento);
        r.setPopularity(5.0);
        return new PersonSummaryDTO(r, null);
    }

    private static TmdbPersonCreditDTO credito(long id, String titulo) {
        TmdbPersonCreditDTO c = new TmdbPersonCreditDTO();
        c.setId(id);
        c.setTitle(titulo);
        c.setReleaseDate("1990-01-01");
        return c;
    }

    private static Franchise franquia(long id, String nome, String slug) {
        Franchise f = new Franchise(nome);
        f.setId(id);
        f.setSlug(slug);
        return f;
    }

    private static FranchiseSummaryDTO resumo(String slug, String nome) {
        return new FranchiseSummaryDTO(slug, nome, "/poster.jpg", null, 2, 1977, 1980, "FRANQUIA");
    }

    private static TmdbCollectionDetailDTO.Part parte(long id, String titulo, String data) {
        TmdbCollectionDetailDTO.Part p = new TmdbCollectionDetailDTO.Part();
        p.setId(id);
        p.setTitle(titulo);
        p.setReleaseDate(data);
        return p;
    }

    private static Movie filmeLocal(long id, long tmdbId, String titulo, Franchise franquia) {
        Movie m = new Movie(titulo, 2014, 8.4, null, franquia);
        m.setId(id);
        m.setTmdbId(tmdbId);
        m.setSlug(titulo.toLowerCase().replace(' ', '-'));
        return m;
    }
}
