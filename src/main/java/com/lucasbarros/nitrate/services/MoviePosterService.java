package com.lucasbarros.nitrate.services;

import com.lucasbarros.nitrate.dto.MoviePosterDTO;
import com.lucasbarros.nitrate.entities.Movie;
import com.lucasbarros.nitrate.entities.Review;
import com.lucasbarros.nitrate.entities.User;
import com.lucasbarros.nitrate.entities.UserMoviePoster;
import com.lucasbarros.nitrate.repositories.MovieRepository;
import com.lucasbarros.nitrate.repositories.ReviewRepository;
import com.lucasbarros.nitrate.repositories.UserMoviePosterRepository;
import com.lucasbarros.nitrate.services.exceptions.ResourceNotFoundException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * O pôster que a pessoa escolhe para um filme no perfil dela. A escolha fica em tb_user_movie_poster
 * (vale mesmo sem registro do filme, ex.: trocado nos favoritos) e é copiada para todos os registros
 * dela do filme (tb_review.poster_path), que é de onde as reviews e o diário leem.
 */
@Service
public class MoviePosterService {

    @Autowired private UserMoviePosterRepository userMoviePosterRepository;
    @Autowired private ReviewRepository reviewRepository;
    @Autowired private MovieRepository movieRepository;
    @Autowired private PosterService posterService;

    /** troca direto (sem review): `caminho` nulo ou vazio volta ao pôster do filme */
    @Transactional
    public MoviePosterDTO definir(User eu, Long movieId, String caminho) {
        Movie filme = movieRepository.findById(movieId)
                .orElseThrow(() -> new ResourceNotFoundException("Filme não encontrado. Id: " + movieId));
        String poster = posterService.conferirFilme(filme, caminho);
        guardar(eu, filme, poster);
        for (Review r : reviewRepository.findByUserAndMovieOrderByCreatedAtDesc(eu, filme)) r.setPosterPath(poster);
        return new MoviePosterDTO(filme.getId(), poster != null ? poster : filme.getPosterPath(), poster != null);
    }

    /** grava a escolha já conferida (PosterService.conferirFilme); nulo = o pôster do filme */
    @Transactional
    public void guardar(User user, Movie filme, String poster) {
        Optional<UserMoviePoster> atual = userMoviePosterRepository.findByUserAndMovie(user, filme);
        if (poster == null) {
            atual.ifPresent(userMoviePosterRepository::delete);
        } else if (atual.isPresent()) {
            atual.get().setPosterPath(poster);
        } else {
            userMoviePosterRepository.save(new UserMoviePoster(user, filme, poster));
        }
    }

    /** a escolha da pessoa para o filme, ou nulo */
    @Transactional(readOnly = true)
    public String escolhido(User user, Movie filme) {
        return userMoviePosterRepository.findByUserAndMovie(user, filme).map(UserMoviePoster::getPosterPath).orElse(null);
    }

    /** todas as escolhas da pessoa: id do filme -> pôster */
    @Transactional(readOnly = true)
    public Map<Long, String> doUsuario(User user) {
        Map<Long, String> posteres = new HashMap<>();
        for (UserMoviePoster p : userMoviePosterRepository.findByUser(user)) posteres.put(p.getMovie().getId(), p.getPosterPath());
        return posteres;
    }
}
