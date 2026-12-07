package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.dto.GlobalSearchDTO;
import com.lucasbarros.nitrate.services.SearchService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.text.Normalizer;

@RestController
@RequestMapping("/search")
public class SearchResource {

    @Autowired
    private SearchService searchService;

    // a busca global: franquias, filmes, séries, pessoas e gêneros agrupados (limit: resultados por grupo, até 20)
    @GetMapping
    public GlobalSearchDTO pesquisar(@RequestParam(defaultValue = "") String q,
                                     @RequestParam(required = false) Integer limit) {
        return searchService.pesquisar(Normalizer.normalize(q, Normalizer.Form.NFC), limit);
    }
}
