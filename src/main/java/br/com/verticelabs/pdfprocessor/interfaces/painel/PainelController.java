package br.com.verticelabs.pdfprocessor.interfaces.painel;

import br.com.verticelabs.pdfprocessor.application.painel.PainelConsultaService;
import br.com.verticelabs.pdfprocessor.application.painel.PainelFiltro;
import br.com.verticelabs.pdfprocessor.application.painel.PainelRecalculoService;
import br.com.verticelabs.pdfprocessor.application.painel.PainelRespostas;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/painel-executivo")
@RequiredArgsConstructor
public class PainelController {

    private final PainelConsultaService consultaService;
    private final PainelRecalculoService recalculoService;

    @GetMapping("/kpis")
    public Mono<PainelRespostas.Kpis> kpis(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.kpis(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/por-ano")
    public Mono<PainelRespostas.PorAno> porAno(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.porAno(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/composicao")
    public Mono<PainelRespostas.Composicao> composicao(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.composicao(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/ranking")
    public Mono<PainelRespostas.Ranking> ranking(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return consultaService.ranking(filtro(ano, empresaId, status, impacto, validado, ativo), page, size);
    }

    @GetMapping("/pipeline")
    public Mono<PainelRespostas.Pipeline> pipeline(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.pipeline(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/alertas")
    public Mono<PainelRespostas.Alertas> alertas(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.alertas(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/mediana")
    public Mono<PainelRespostas.Mediana> mediana(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.mediana(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/concentracao")
    public Mono<PainelRespostas.Concentracao> concentracao(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.concentracao(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/por-empresa")
    public Mono<PainelRespostas.PorEmpresa> porEmpresa(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.porEmpresa(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/por-tipo")
    public Mono<PainelRespostas.PorTipo> porTipo(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.porTipo(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/funil")
    public Mono<PainelRespostas.Funil> funil(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.funil(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/fila-pdf")
    public Mono<PainelRespostas.FilaPdf> filaPdf(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.filaPdf(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/cobertura")
    public Mono<PainelRespostas.Cobertura> cobertura(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.cobertura(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/lancamentos-origem")
    public Mono<PainelRespostas.Somas> lancamentosOrigem(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.lancamentosOrigem(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/lancamentos-rubrica")
    public Mono<PainelRespostas.Somas> lancamentosRubrica(
            @RequestParam(required = false) Integer ano,
            @RequestParam(required = false) String empresaId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String impacto,
            @RequestParam(required = false) String validado,
            @RequestParam(required = false, defaultValue = "true") String ativo) {
        return consultaService.lancamentosRubrica(filtro(ano, empresaId, status, impacto, validado, ativo));
    }

    @GetMapping("/status")
    public Mono<PainelRespostas.Status> status() {
        return recalculoService.status();
    }

    @PostMapping("/recalcular")
    public Mono<PainelRespostas.Status> recalcular() {
        return recalculoService.iniciar();
    }

    private PainelFiltro filtro(
            Integer ano,
            String empresaId,
            String status,
            String impacto,
            String validado,
            String ativo) {
        return new PainelFiltro(
                ano,
                emBranco(empresaId),
                emBranco(status),
                emBranco(impacto),
                booleanoOpcional(validado),
                ativoFiltro(ativo));
    }

    private static String emBranco(String valor) {
        if (valor == null || valor.isBlank() || "todos".equalsIgnoreCase(valor)) {
            return null;
        }
        return valor.trim();
    }

    private static Boolean booleanoOpcional(String valor) {
        if (valor == null || valor.isBlank() || "todos".equalsIgnoreCase(valor)) {
            return null;
        }
        return Boolean.valueOf(valor);
    }

    private static Boolean ativoFiltro(String valor) {
        if ("todos".equalsIgnoreCase(valor)) {
            return null;
        }
        if ("false".equalsIgnoreCase(valor)) {
            return Boolean.FALSE;
        }
        return Boolean.TRUE;
    }
}
