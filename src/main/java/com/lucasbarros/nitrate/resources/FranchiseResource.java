package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.dto.FranchiseCatalogItemDTO;
import com.lucasbarros.nitrate.dto.FranchiseDTO;
import com.lucasbarros.nitrate.dto.FranchiseSummaryDTO;
import com.lucasbarros.nitrate.services.FranchiseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.text.Normalizer;
import java.util.List;

@RestController
@RequestMapping("/franchises")
public class FranchiseResource {

    @Autowired
    private FranchiseService franchiseService;

    // o catálogo: as franquias conhecidas, com a ficha e de que franquia cada uma é parte
    @GetMapping
    public List<FranchiseCatalogItemDTO> catalogo() {
        return franchiseService.catalogo();
    }

    @GetMapping("/search")
    public List<FranchiseSummaryDTO> pesquisar(@RequestParam(defaultValue = "") String q,
                                               @RequestParam(required = false) Integer limit,
                                               @RequestParam(required = false) String category) {
        return franchiseService.pesquisar(Normalizer.normalize(q, Normalizer.Form.NFC), limit, category);
    }

    // a página da franquia ("toy-story"): todos os filmes da saga, em ordem de lançamento
    @GetMapping("/{slug}")
    public FranchiseDTO detalhe(@PathVariable String slug) {
        return franchiseService.detalhe(slug);
    }
}
