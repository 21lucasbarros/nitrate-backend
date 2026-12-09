package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.dto.ReportRequestDTO;
import com.lucasbarros.nitrate.security.CustomUserDetails;
import com.lucasbarros.nitrate.services.ReportService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** denunciar perfis, reviews, registros de série, listas e comentários; a fila fica no painel de admin */
@RestController
@RequestMapping("/reports")
public class ReportResource {

    @Autowired
    private ReportService reportService;

    @PostMapping
    public ResponseEntity<Void> denunciar(@AuthenticationPrincipal CustomUserDetails principal,
                                          @RequestBody ReportRequestDTO request) {
        reportService.denunciar(principal.getUser(), request);
        return ResponseEntity.noContent().build();
    }
}
