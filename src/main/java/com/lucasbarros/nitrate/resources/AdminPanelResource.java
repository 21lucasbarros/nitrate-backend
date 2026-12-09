package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.dto.AdminAchievementAwardDTO;
import com.lucasbarros.nitrate.dto.AdminBadgeAwardDTO;
import com.lucasbarros.nitrate.dto.AdminReportDTO;
import com.lucasbarros.nitrate.dto.AdminStatsDTO;
import com.lucasbarros.nitrate.dto.AchievementAwardDTO;
import com.lucasbarros.nitrate.dto.AchievementDTO;
import com.lucasbarros.nitrate.dto.BadgeAwardDTO;
import com.lucasbarros.nitrate.dto.BadgeDTO;
import com.lucasbarros.nitrate.services.AchievementService;
import com.lucasbarros.nitrate.services.AdminService;
import com.lucasbarros.nitrate.services.BadgeService;
import com.lucasbarros.nitrate.services.ReportService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/** painel de admin no site; o acesso (contas de ADMIN_EMAILS) é conferido no SecurityConfig */
@RestController
@RequestMapping("/admin")
public class AdminPanelResource {

    @Autowired
    private AdminService adminService;

    @Autowired
    private BadgeService badgeService;

    @Autowired
    private AchievementService achievementService;

    @Autowired
    private ReportService reportService;

    @GetMapping("/stats")
    public AdminStatsDTO stats() {
        return adminService.stats();
    }

    // todos os selos que existem, para o admin escolher
    @GetMapping("/badges/catalog")
    public List<BadgeDTO> catalogo() {
        return badgeService.catalogo();
    }

    // selos já concedidos, do mais recente para o mais antigo
    @GetMapping("/badges")
    public List<AdminBadgeAwardDTO> concedidos() {
        return badgeService.todos();
    }

    @GetMapping("/users/{username}/badges")
    public List<BadgeDTO> selosDoUsuario(@PathVariable String username) {
        return badgeService.doUsuario(username);
    }

    // concede (ou atualiza a nota de) um selo; corpo opcional: {"note": "..."}
    @PutMapping("/users/{username}/badges/{type}")
    public BadgeDTO conceder(@PathVariable String username, @PathVariable String type,
                             @RequestBody(required = false) BadgeAwardDTO request) {
        return badgeService.conceder(username, type, request == null ? null : request.note());
    }

    @DeleteMapping("/users/{username}/badges/{type}")
    public ResponseEntity<Void> remover(@PathVariable String username, @PathVariable String type) {
        badgeService.remover(username, type);
        return ResponseEntity.noContent().build();
    }

    // conquistas concedidas, da mais recente para a mais antiga
    @GetMapping("/achievements")
    public List<AdminAchievementAwardDTO> conquistas() {
        return achievementService.todas();
    }

    // concede a conquista à mão; corpo: {"subject": "robert-pattinson"} ou {"subject": "giovanna"}
    @PutMapping("/users/{username}/achievements/{type}")
    public AchievementDTO concederConquista(@PathVariable String username, @PathVariable String type,
                                            @RequestBody AchievementAwardDTO request) {
        return achievementService.concederManual(username, type, request == null ? null : request.subject());
    }

    @DeleteMapping("/achievements/{id}")
    public ResponseEntity<Void> removerConquista(@PathVariable Long id) {
        achievementService.revogar(id);
        return ResponseEntity.noContent().build();
    }

    // denúncias: as abertas, da mais recente para a mais antiga; ?all=true traz também as resolvidas
    @GetMapping("/reports")
    public List<AdminReportDTO> denuncias(@RequestParam(defaultValue = "false") boolean all) {
        return reportService.fila(all);
    }

    @GetMapping("/reports/open-count")
    public Map<String, Long> denunciasAbertas() {
        return Map.of("count", reportService.abertas());
    }

    @PostMapping("/reports/{id}/dismiss")
    public ResponseEntity<Void> dispensarDenuncia(@PathVariable Long id) {
        reportService.dispensar(id);
        return ResponseEntity.noContent().build();
    }

    // apaga o conteúdo denunciado (no perfil: limpa a bio, as redes, a foto e o fundo)
    @PostMapping("/reports/{id}/remove")
    public ResponseEntity<Void> removerConteudo(@PathVariable Long id) {
        reportService.remover(id);
        return ResponseEntity.noContent().build();
    }
}
