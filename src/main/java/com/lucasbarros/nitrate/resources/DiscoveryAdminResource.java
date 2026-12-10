package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.services.DiscoveryService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

/**
 * Atualização manual ou agendada do pool curado da seção "Descubra algo novo".
 * Protegido por /admin/** (mesmo segredo das demais tarefas em SecurityConfig).
 */
@RestController
@RequestMapping("/admin/discovery/refresh")
public class DiscoveryAdminResource {

    @Autowired
    private DiscoveryService discoveryService;

    @RequestMapping(method = {RequestMethod.GET, RequestMethod.POST})
    public DiscoveryService.ResultadoAtualizacao atualizar() {
        return discoveryService.atualizarPool();
    }
}
