package com.lucasbarros.nitrate.resources;

import com.lucasbarros.nitrate.services.NomesEmPortuguesBackfillService;
import com.lucasbarros.nitrate.services.NomesEmPortuguesBackfillService.ResultadoNomes;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;

/**
 * Troca pelos nomes em português (ou em inglês) os que foram guardados no alfabeto original. Roda
 * sozinho em segundo plano quando a API sobe e também pode ser chamado em /admin/names (protegido
 * pelo segredo do /admin).
 */
@RestController
@RequestMapping("/admin/names")
public class NomesAdminResource implements ApplicationRunner {

    // limita cada chamada; o que faltar continua na próxima
    private static final Duration ORCAMENTO = Duration.ofSeconds(90);
    // na inicialização não há quem espere a resposta: dá para ir mais longe
    private static final Duration ORCAMENTO_INICIALIZACAO = Duration.ofMinutes(15);

    @Autowired
    private NomesEmPortuguesBackfillService nomesEmPortuguesBackfillService;

    @Override
    public void run(ApplicationArguments args) {
        nomesEmPortuguesBackfillService.corrigirEmSegundoPlano(ORCAMENTO_INICIALIZACAO);
    }

    // GET para as tarefas agendadas; POST para chamadas manuais
    @RequestMapping(method = {RequestMethod.GET, RequestMethod.POST})
    public ResultadoNomes corrigir() {
        return nomesEmPortuguesBackfillService.corrigir(ORCAMENTO);
    }
}
