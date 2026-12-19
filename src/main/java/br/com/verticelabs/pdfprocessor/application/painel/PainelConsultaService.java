package br.com.verticelabs.pdfprocessor.application.painel;

import br.com.verticelabs.pdfprocessor.domain.model.EstudoResumoAno;
import br.com.verticelabs.pdfprocessor.domain.model.PayrollDocument;
import br.com.verticelabs.pdfprocessor.domain.model.PayrollEntry;
import br.com.verticelabs.pdfprocessor.domain.model.Person;
import br.com.verticelabs.pdfprocessor.domain.model.PersonStatus;
import br.com.verticelabs.pdfprocessor.infrastructure.excel.ExcelResumoGeralHelper;
import lombok.RequiredArgsConstructor;
import org.bson.Document;
import org.bson.types.Decimal128;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.ReactiveMongoTemplate;
import org.springframework.data.mongodb.core.aggregation.Aggregation;
import org.springframework.data.mongodb.core.aggregation.AggregationExpression;
import org.springframework.data.mongodb.core.aggregation.ConditionalOperators;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.springframework.data.mongodb.core.aggregation.Aggregation.count;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.group;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.limit;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.match;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.newAggregation;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.sort;
import static org.springframework.data.mongodb.core.aggregation.Aggregation.unwind;

@Service
@RequiredArgsConstructor
public class PainelConsultaService {

    private static final RoundingMode RM = RoundingMode.HALF_UP;
    private static final String AVISO_TIPO =
            "Dois IR no mesmo ano-calendário colapsam no último documento lido pelo fluxo.";

    private final PainelEscopoService escopoService;
    private final ReactiveMongoTemplate mongoTemplate;

    public Mono<PainelRespostas.Kpis> kpis(PainelFiltro filtro) {
        return carregar(filtro).map(recorte -> kpisDe(recorte, filtro));
    }

    public Mono<PainelRespostas.PorAno> porAno(PainelFiltro filtro) {
        return carregar(filtro).flatMap(recorte -> {
            if (recorte.vazio() || filtro.recorteAno()) {
                PainelRespostas.Kpis kpis = kpisDe(recorte, filtro);
                List<PainelRespostas.AnoItem> anos = filtro.ano() == null || recorte.vazio()
                        ? List.of()
                        : List.of(new PainelRespostas.AnoItem(
                                filtro.ano(), kpis.principal(), kpis.correcao(), kpis.liquido()));
                return Mono.just(new PainelRespostas.PorAno(anos, filtro.recorteAno()));
            }
            Criteria criteria = criteriosLinha(recorte.escopo(), filtro, recorte.clientes());
            Aggregation aggregation = newAggregation(
                    match(criteria),
                    group("anoCalendario")
                            .sum(decimal("principal")).as("principal")
                            .sum(decimal("valorCorrecao")).as("correcao")
                            .sum(decimal("liquidoAno")).as("liquido"),
                    sort(Sort.Direction.ASC, "_id"));
            return mongoTemplate.aggregate(aggregation, EstudoResumoAno.class, Document.class)
                    .map(doc -> new PainelRespostas.AnoItem(
                            inteiro(doc.get("_id")),
                            dinheiro(doc, "principal"),
                            dinheiro(doc, "correcao"),
                            dinheiro(doc, "liquido")))
                    .collectList()
                    .map(anos -> new PainelRespostas.PorAno(anos, false));
        });
    }

    public Mono<PainelRespostas.Composicao> composicao(PainelFiltro filtro) {
        return carregar(filtro).map(recorte -> {
            Soma soma = somar(recorte.clientes(), filtro.recorteAno());
            return new PainelRespostas.Composicao(
                    soma.principal(), soma.correcao(), soma.honorarios(), soma.liquido(), soma.bruto(),
                    filtro.recorteAno());
        });
    }

    public Mono<PainelRespostas.Ranking> ranking(PainelFiltro filtro, int page, int size) {
        int pagina = Math.max(page, 0);
        int tamanho = Math.min(Math.max(size, 1), 50);
        return carregar(filtro).map(recorte -> {
            List<Cliente> ordenados = new ArrayList<>(recorte.clientes());
            ordenados.sort(Comparator.comparing((Cliente c) -> valor(c, filtro).liquido()).reversed());
            Soma total = somar(ordenados, filtro.recorteAno());
            int de = Math.min(pagina * tamanho, ordenados.size());
            int ate = Math.min(de + tamanho, ordenados.size());
            List<PainelRespostas.RankingItem> itens = new ArrayList<>();
            for (Cliente cliente : ordenados.subList(de, ate)) {
                Dinheiro d = valor(cliente, filtro);
                BigDecimal participacao = total.liquido().compareTo(BigDecimal.ZERO) == 0
                        ? BigDecimal.ZERO
                        : d.liquido().divide(total.liquido(), 4, RM);
                String empresa = empresaLabel(cliente);
                itens.add(new PainelRespostas.RankingItem(
                        cliente.id(), cliente.nome(), cliente.cpf(), empresa,
                        d.liquido(), d.bruto(), d.honorarios(), participacao,
                        cliente.validado(), cliente.anosImpacto() > 0));
            }
            return new PainelRespostas.Ranking(itens, pagina, tamanho, ordenados.size(), filtro.recorteAno());
        });
    }

    public Mono<PainelRespostas.Pipeline> pipeline(PainelFiltro filtro) {
        return carregar(filtro).map(recorte -> {
            BigDecimal validado = BigDecimal.ZERO;
            BigDecimal restante = BigDecimal.ZERO;
            for (Cliente cliente : recorte.clientes()) {
                BigDecimal liquido = valor(cliente, filtro).liquido();
                if (cliente.validado()) {
                    validado = validado.add(liquido);
                } else {
                    restante = restante.add(liquido);
                }
            }
            return new PainelRespostas.Pipeline(validado, restante, filtro.recorteAno());
        });
    }

    public Mono<PainelRespostas.Alertas> alertas(PainelFiltro filtro) {
        return carregar(filtro).flatMap(recorte -> {
            if (recorte.vazio()) {
                return Mono.just(new PainelRespostas.Alertas(0, 0, 0));
            }
            List<String> cpfs = recorte.cpfsAlerta();
            List<String> pessoasComLinha = recorte.clientes().stream().map(Cliente::id).toList();
            Mono<Long> erros = contarClientesDocumento(recorte.escopo(), cpfs, "ERROR", null);
            Mono<Long> revisao = contarClientesDocumento(recorte.escopo(), cpfs, null, List.of("REVIEW", "REJECT"));
            Mono<Long> fallback = contarFallback(recorte.escopo(), filtro, pessoasComLinha);
            return erros.flatMap(e -> revisao.flatMap(r -> fallback.map(
                    f -> new PainelRespostas.Alertas(e, r, f))));
        });
    }

    public Mono<PainelRespostas.Mediana> mediana(PainelFiltro filtro) {
        return carregar(filtro).map(recorte -> {
            List<BigDecimal> valores = recorte.clientes().stream()
                    .filter(c -> c.anosImpacto() > 0)
                    .map(c -> valor(c, filtro).liquido())
                    .sorted()
                    .toList();
            if (valores.isEmpty()) {
                return new PainelRespostas.Mediana(BigDecimal.ZERO, BigDecimal.ZERO, 0);
            }
            BigDecimal soma = valores.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal ticket = soma.divide(BigDecimal.valueOf(valores.size()), 2, RM);
            BigDecimal medianaValor;
            int meio = valores.size() / 2;
            if (valores.size() % 2 == 1) {
                medianaValor = valores.get(meio);
            } else {
                medianaValor = valores.get(meio - 1).add(valores.get(meio)).divide(new BigDecimal("2"), 2, RM);
            }
            return new PainelRespostas.Mediana(medianaValor, ticket, valores.size());
        });
    }

    public Mono<PainelRespostas.Concentracao> concentracao(PainelFiltro filtro) {
        return carregar(filtro).map(recorte -> {
            List<BigDecimal> valores = recorte.clientes().stream()
                    .map(c -> valor(c, filtro).liquido())
                    .sorted(Comparator.reverseOrder())
                    .toList();
            BigDecimal total = valores.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            return new PainelRespostas.Concentracao(
                    fatia(valores, 5, total),
                    fatia(valores, 10, total),
                    fatia(valores, 20, total),
                    total);
        });
    }

    public Mono<PainelRespostas.PorEmpresa> porEmpresa(PainelFiltro filtro) {
        return carregar(filtro).map(recorte -> {
            Map<String, EmpresaAcum> mapa = new LinkedHashMap<>();
            for (Cliente cliente : recorte.clientes()) {
                String chave = cliente.empresaId() == null ? "" : cliente.empresaId();
                EmpresaAcum acum = mapa.computeIfAbsent(chave, k -> new EmpresaAcum(
                        cliente.empresaId(), cliente.empresaSigla(), cliente.empresaNome()));
                acum.liquido = acum.liquido.add(valor(cliente, filtro).liquido());
                acum.clientes++;
            }
            List<PainelRespostas.EmpresaItem> itens = mapa.values().stream()
                    .sorted(Comparator.comparing((EmpresaAcum e) -> e.liquido).reversed())
                    .map(e -> new PainelRespostas.EmpresaItem(
                            e.id, e.sigla == null ? "" : e.sigla, e.nome == null ? "" : e.nome, e.liquido, e.clientes))
                    .toList();
            return new PainelRespostas.PorEmpresa(itens, filtro.recorteAno());
        });
    }

    public Mono<PainelRespostas.PorTipo> porTipo(PainelFiltro filtro) {
        return carregar(filtro).flatMap(recorte -> {
            if (recorte.vazio() || recorte.clientes().isEmpty()) {
                return Mono.just(new PainelRespostas.PorTipo(List.of(), List.of(), AVISO_TIPO));
            }
            Criteria criteria = criteriosLinha(recorte.escopo(), filtro, recorte.clientes());
            return agruparTipo(criteria, "tipoDeclaracao")
                    .flatMap(declaracao -> agruparTipo(criteria, "tipoTributacao")
                            .map(tributacao -> new PainelRespostas.PorTipo(declaracao, tributacao, AVISO_TIPO)));
        });
    }

    public Mono<PainelRespostas.Funil> funil(PainelFiltro filtro) {
        return escopoService.escopo().flatMap(escopo -> {
            if (escopo.semAcesso()) {
                return Mono.just(new PainelRespostas.Funil(List.of(), 0, 0));
            }
            Aggregation aggregation = newAggregation(
                    match(criteriosPessoa(escopo, filtro)),
                    group("status", "ativo").count().as("total"));
            return mongoTemplate.aggregate(aggregation, Person.class, Document.class)
                    .collectList()
                    .map(this::funilDe);
        });
    }

    public Mono<PainelRespostas.FilaPdf> filaPdf(PainelFiltro filtro) {
        return escopoService.escopo().flatMap(escopo -> {
            if (escopo.semAcesso()) {
                return Mono.just(new PainelRespostas.FilaPdf(List.of(), List.of()));
            }
            Criteria base = escopo.criterioTenant() == null ? new Criteria() : escopo.criterioTenant();
            return contarCampo(PayrollDocument.class, base, "status")
                    .flatMap(porStatus -> contarCampo(PayrollDocument.class, base, "tipo")
                            .map(porTipo -> new PainelRespostas.FilaPdf(porStatus, porTipo)));
        });
    }

    public Mono<PainelRespostas.Cobertura> cobertura(PainelFiltro filtro) {
        return escopoService.escopo().flatMap(escopo -> {
            if (escopo.semAcesso()) {
                return Mono.just(new PainelRespostas.Cobertura(List.of()));
            }
            Aggregation aggregation = newAggregation(
                    match(escopo.criterioTenant() == null ? new Criteria() : escopo.criterioTenant()),
                    unwind("mesesDetectados"),
                    group("mesesDetectados").count().as("total"),
                    sort(Sort.Direction.ASC, "_id"),
                    limit(240));
            return mongoTemplate.aggregate(aggregation, PayrollDocument.class, Document.class)
                    .map(doc -> new PainelRespostas.CoberturaItem(
                            String.valueOf(doc.get("_id")),
                            longo(doc.get("total"))))
                    .collectList()
                    .map(PainelRespostas.Cobertura::new);
        });
    }

    public Mono<PainelRespostas.Somas> lancamentosOrigem(PainelFiltro filtro) {
        return somarLancamentos(filtro, "origem", null);
    }

    public Mono<PainelRespostas.Somas> lancamentosRubrica(PainelFiltro filtro) {
        return somarLancamentos(filtro, "rubricaCodigo", "rubricaDescricao");
    }

    private Mono<Recorte> carregar(PainelFiltro filtro) {
        return escopoService.escopo().flatMap(escopo -> {
            if (escopo.semAcesso()) {
                return Mono.just(Recorte.vazio(escopo));
            }
            Query existe = new Query();
            if (escopo.criterioTenant() != null) {
                existe.addCriteria(escopo.criterioTenant());
            }
            return mongoTemplate.exists(existe, EstudoResumoAno.class).flatMap(tem -> {
                if (!Boolean.TRUE.equals(tem)) {
                    return contarPessoas(escopo, filtro).map(n -> Recorte.semLinhas(escopo, n));
                }
                Aggregation aggregation = newAggregation(
                        match(criteriosLinha(escopo, filtro, null)),
                        group("personId")
                                .first("nome").as("nome")
                                .first("cpf").as("cpf")
                                .first("empresaId").as("empresaId")
                                .first("empresaSigla").as("empresaSigla")
                                .first("empresaNome").as("empresaNome")
                                .first("percentualFracao").as("percentualFracao")
                                .first("validado").as("validado")
                                .max("calculadoEm").as("calculadoEm")
                                .max("dataPagamentoSelic").as("dataPagamentoSelic")
                                .sum(decimal("principal")).as("principal")
                                .sum(decimal("valorCorrecao")).as("correcao")
                                .sum(decimal("principalMaisCorrecao")).as("bruto")
                                .sum(decimal("honorariosAno")).as("honorarios")
                                .sum(decimal("liquidoAno")).as("liquido")
                                .sum(ConditionalOperators.when(
                                                Criteria.where("observacao").is(ExcelResumoGeralHelper.OBS_IMPACTO))
                                        .then(1).otherwise(0)).as("anosImpacto"));
                return mongoTemplate.aggregate(aggregation, EstudoResumoAno.class, Document.class)
                        .map(this::clienteDe)
                        .collectList()
                        .flatMap(todos -> pessoasAlerta(escopo, filtro, todos).map(alerta -> {
                            List<Cliente> filtrados = aplicarImpacto(todos, filtro);
                            return new Recorte(
                                    escopo, filtrados, alerta.pessoas(), false, alerta.cpfs(), todos.size());
                        }));
            });
        });
    }

    private Mono<AlertaPessoas> pessoasAlerta(PainelEscopo escopo, PainelFiltro filtro, List<Cliente> comLinha) {
        Query query = new Query(criteriosPessoa(escopo, filtro));
        query.fields().include("cpf");
        return mongoTemplate.find(query, Person.class)
                .collectList()
                .map(pessoas -> {
                    List<String> idsComLinha = comLinha.stream().map(Cliente::id).toList();
                    List<String> cpfs;
                    String impacto = filtro.impacto();
                    if ("COM_IMPACTO".equals(impacto)) {
                        cpfs = comLinha.stream().filter(c -> c.anosImpacto() > 0).map(Cliente::cpf).filter(Objects::nonNull).toList();
                    } else if ("SEM_IMPACTO".equals(impacto)) {
                        cpfs = comLinha.stream().filter(c -> c.anosImpacto() == 0).map(Cliente::cpf).filter(Objects::nonNull).toList();
                    } else if ("SEM_ESTUDO".equals(impacto)) {
                        cpfs = pessoas.stream()
                                .filter(p -> !idsComLinha.contains(p.getId()))
                                .map(Person::getCpf)
                                .filter(Objects::nonNull)
                                .toList();
                    } else {
                        cpfs = pessoas.stream().map(Person::getCpf).filter(Objects::nonNull).toList();
                    }
                    return new AlertaPessoas(pessoas.size(), cpfs);
                });
    }

    private PainelRespostas.Kpis kpisDe(Recorte recorte, PainelFiltro filtro) {
        List<Cliente> base = recorte.clientes();
        String impacto = filtro.impacto();
        long com;
        long sem;
        long semEstudo;
        if ("COM_IMPACTO".equals(impacto)) {
            com = base.size();
            sem = 0;
            semEstudo = 0;
        } else if ("SEM_IMPACTO".equals(impacto)) {
            com = 0;
            sem = base.size();
            semEstudo = 0;
        } else if ("SEM_ESTUDO".equals(impacto)) {
            com = 0;
            sem = 0;
            semEstudo = Math.max(0, recorte.pessoas() - recorte.linhasAntesDoImpacto());
        } else {
            com = base.stream().filter(c -> c.anosImpacto() > 0).count();
            sem = base.stream().filter(c -> c.anosImpacto() == 0).count();
            semEstudo = Math.max(0, recorte.pessoas() - recorte.linhasAntesDoImpacto());
        }
        Soma soma = somar(base, filtro.recorteAno());
        Instant atualizado = null;
        LocalDate selic = null;
        for (Cliente cliente : base) {
            if (cliente.calculadoEm() != null && (atualizado == null || cliente.calculadoEm().isAfter(atualizado))) {
                atualizado = cliente.calculadoEm();
            }
            if (cliente.dataPagamentoSelic() != null && (selic == null || cliente.dataPagamentoSelic().isAfter(selic))) {
                selic = cliente.dataPagamentoSelic();
            }
        }
        return new PainelRespostas.Kpis(
                soma.liquido(), soma.bruto(), soma.correcao(), soma.principal(), soma.honorarios(),
                com, sem, semEstudo,
                atualizado == null ? null : atualizado.toString(),
                selic == null ? null : selic.toString(),
                recorte.vazio(),
                filtro.recorteAno());
    }

    private Mono<PainelRespostas.Somas> somarLancamentos(PainelFiltro filtro, String campo, String descricao) {
        return escopoService.escopo().flatMap(escopo -> {
            if (escopo.semAcesso()) {
                return Mono.just(new PainelRespostas.Somas(List.of(), BigDecimal.ZERO));
            }
            var grupo = group(campo).sum(decimal("valor")).as("total");
            if (descricao != null) {
                grupo = grupo.first(descricao).as("descricao");
            }
            Aggregation aggregation = newAggregation(
                    match(escopo.criterioTenant() == null ? new Criteria() : escopo.criterioTenant()),
                    grupo,
                    sort(Sort.Direction.DESC, "total"),
                    limit(descricao == null ? 20 : 30));
            return mongoTemplate.aggregate(aggregation, PayrollEntry.class, Document.class)
                    .map(doc -> new PainelRespostas.SomaItem(
                            texto(doc.get("_id")),
                            descricao == null ? null : texto(doc.get("descricao")),
                            dinheiro(doc, "total")))
                    .collectList()
                    .map(itens -> {
                        BigDecimal total = itens.stream()
                                .map(PainelRespostas.SomaItem::total)
                                .reduce(BigDecimal.ZERO, BigDecimal::add);
                        return new PainelRespostas.Somas(itens, total);
                    });
        });
    }

    private Mono<List<PainelRespostas.TipoItem>> agruparTipo(Criteria criteria, String campo) {
        Aggregation aggregation = newAggregation(
                match(criteria),
                group(campo).sum(decimal("liquidoAno")).as("liquido").count().as("linhas"),
                sort(Sort.Direction.DESC, "liquido"));
        return mongoTemplate.aggregate(aggregation, EstudoResumoAno.class, Document.class)
                .map(doc -> new PainelRespostas.TipoItem(
                        texto(doc.get("_id")),
                        dinheiro(doc, "liquido"),
                        longo(doc.get("linhas"))))
                .collectList();
    }

    private Mono<List<PainelRespostas.ContagemItem>> contarCampo(Class<?> tipo, Criteria base, String campo) {
        Aggregation aggregation = newAggregation(
                match(base),
                group(campo).count().as("total"),
                sort(Sort.Direction.DESC, "total"));
        return mongoTemplate.aggregate(aggregation, tipo, Document.class)
                .map(doc -> new PainelRespostas.ContagemItem(texto(doc.get("_id")), longo(doc.get("total"))))
                .collectList();
    }

    private Mono<Long> contarClientesDocumento(
            PainelEscopo escopo, List<String> cpfs, String status, List<String> recomendacoes) {
        if (cpfs == null || cpfs.isEmpty()) {
            return Mono.just(0L);
        }
        Criteria criteria = new Criteria().andOperator(partesTenantE(escopo, Criteria.where("cpf").in(cpfs)));
        if (status != null) {
            criteria = criteria.and("status").is(status);
        }
        if (recomendacoes != null) {
            criteria = criteria.and("validationRecommendation").in(recomendacoes);
        }
        Aggregation aggregation = newAggregation(
                match(criteria),
                group("tenantId", "cpf"),
                count().as("total"));
        return mongoTemplate.aggregate(aggregation, PayrollDocument.class, Document.class)
                .next()
                .map(doc -> longo(doc.get("total")))
                .defaultIfEmpty(0L);
    }

    private Mono<Long> contarFallback(PainelEscopo escopo, PainelFiltro filtro, List<String> personIds) {
        if (personIds == null || personIds.isEmpty()) {
            return Mono.just(0L);
        }
        List<Criteria> partes = new ArrayList<>();
        partes.add(criteriosLinha(escopo, filtro, null));
        partes.add(Criteria.where("personId").in(personIds));
        partes.add(Criteria.where("fallbackPdf").is(true));
        return mongoTemplate.count(Query.query(new Criteria().andOperator(partes)), EstudoResumoAno.class);
    }

    private Mono<Long> contarPessoas(PainelEscopo escopo, PainelFiltro filtro) {
        return mongoTemplate.count(Query.query(criteriosPessoa(escopo, filtro)), Person.class);
    }

    private List<Criteria> partesTenantE(PainelEscopo escopo, Criteria extra) {
        List<Criteria> partes = new ArrayList<>();
        if (escopo.criterioTenant() != null) {
            partes.add(escopo.criterioTenant());
        }
        partes.add(extra);
        return partes;
    }

    private Criteria criteriosPessoa(PainelEscopo escopo, PainelFiltro filtro) {
        List<Criteria> partes = new ArrayList<>();
        if (escopo.criterioTenant() != null) {
            partes.add(escopo.criterioTenant());
        }
        if (filtro.empresaId() != null) {
            partes.add(Criteria.where("empresaId").is(filtro.empresaId()));
        }
        if (Boolean.TRUE.equals(filtro.ativo())) {
            partes.add(Criteria.where("ativo").ne(false));
        } else if (Boolean.FALSE.equals(filtro.ativo())) {
            partes.add(Criteria.where("ativo").is(false));
        }
        if (Boolean.TRUE.equals(filtro.validado())) {
            partes.add(Criteria.where("validado").is(true));
        } else if (Boolean.FALSE.equals(filtro.validado())) {
            partes.add(new Criteria().orOperator(
                    Criteria.where("validado").is(false),
                    Criteria.where("validado").is(null)));
        }
        if (filtro.status() != null) {
            if (PersonStatus.EM_PROCESSAMENTO.name().equals(filtro.status())) {
                partes.add(new Criteria().orOperator(
                        Criteria.where("status").is(PersonStatus.EM_PROCESSAMENTO.name()),
                        Criteria.where("status").is(null),
                        Criteria.where("status").exists(false)));
            } else {
                partes.add(Criteria.where("status").is(filtro.status()));
            }
        }
        return juntar(partes);
    }

    private Criteria criteriosLinha(PainelEscopo escopo, PainelFiltro filtro, List<Cliente> limitar) {
        List<Criteria> partes = new ArrayList<>();
        if (escopo.criterioTenant() != null) {
            partes.add(escopo.criterioTenant());
        }
        if (filtro.ano() != null) {
            partes.add(Criteria.where("anoCalendario").is(filtro.ano()));
        }
        if (filtro.empresaId() != null) {
            partes.add(Criteria.where("empresaId").is(filtro.empresaId()));
        }
        if (filtro.status() != null) {
            partes.add(Criteria.where("status").is(filtro.status()));
        }
        if (Boolean.TRUE.equals(filtro.validado())) {
            partes.add(Criteria.where("validado").is(true));
        } else if (Boolean.FALSE.equals(filtro.validado())) {
            partes.add(Criteria.where("validado").is(false));
        }
        if (Boolean.TRUE.equals(filtro.ativo())) {
            partes.add(Criteria.where("ativo").ne(false));
        } else if (Boolean.FALSE.equals(filtro.ativo())) {
            partes.add(Criteria.where("ativo").is(false));
        }
        if (limitar != null) {
            partes.add(Criteria.where("personId").in(limitar.stream().map(Cliente::id).toList()));
        }
        return juntar(partes);
    }

    private static Criteria juntar(List<Criteria> partes) {
        if (partes.isEmpty()) {
            return new Criteria();
        }
        if (partes.size() == 1) {
            return partes.get(0);
        }
        return new Criteria().andOperator(partes);
    }

    private List<Cliente> aplicarImpacto(List<Cliente> todos, PainelFiltro filtro) {
        if ("COM_IMPACTO".equals(filtro.impacto())) {
            return todos.stream().filter(c -> c.anosImpacto() > 0).toList();
        }
        if ("SEM_IMPACTO".equals(filtro.impacto())) {
            return todos.stream().filter(c -> c.anosImpacto() == 0).toList();
        }
        if ("SEM_ESTUDO".equals(filtro.impacto())) {
            return List.of();
        }
        return todos;
    }

    private Cliente clienteDe(Document doc) {
        return new Cliente(
                texto(doc.get("_id")),
                texto(doc.get("nome")),
                texto(doc.get("cpf")),
                texto(doc.get("empresaId")),
                texto(doc.get("empresaSigla")),
                texto(doc.get("empresaNome")),
                dinheiro(doc, "percentualFracao"),
                Boolean.TRUE.equals(doc.get("validado")) || "true".equals(String.valueOf(doc.get("validado"))),
                dinheiro(doc, "principal"),
                dinheiro(doc, "correcao"),
                dinheiro(doc, "bruto"),
                dinheiro(doc, "honorarios"),
                dinheiro(doc, "liquido"),
                longo(doc.get("anosImpacto")),
                instante(doc.get("calculadoEm")),
                data(doc.get("dataPagamentoSelic")));
    }

    private PainelRespostas.Funil funilDe(List<Document> docs) {
        Map<String, Long> porStatus = new LinkedHashMap<>();
        for (PersonStatus status : PersonStatus.values()) {
            porStatus.put(status.name(), 0L);
        }
        long ativos = 0;
        long inativos = 0;
        for (Document doc : docs) {
            Object id = doc.get("_id");
            String status = null;
            Object ativo = null;
            if (id instanceof Document idDoc) {
                status = idDoc.getString("status");
                ativo = idDoc.get("ativo");
            }
            String chave = status == null || status.isBlank()
                    ? PersonStatus.EM_PROCESSAMENTO.name()
                    : status;
            porStatus.merge(chave, longo(doc.get("total")), Long::sum);
            if (Boolean.FALSE.equals(ativo)) {
                inativos += longo(doc.get("total"));
            } else {
                ativos += longo(doc.get("total"));
            }
        }
        List<PainelRespostas.FunilItem> itens = new ArrayList<>();
        for (PersonStatus status : PersonStatus.values()) {
            itens.add(new PainelRespostas.FunilItem(status.name(), status.getLabel(), porStatus.getOrDefault(status.name(), 0L)));
        }
        porStatus.forEach((chave, total) -> {
            boolean conhecido = false;
            for (PersonStatus status : PersonStatus.values()) {
                if (status.name().equals(chave)) {
                    conhecido = true;
                    break;
                }
            }
            if (!conhecido) {
                itens.add(new PainelRespostas.FunilItem(chave, chave, total));
            }
        });
        return new PainelRespostas.Funil(itens, ativos, inativos);
    }

    private Dinheiro valor(Cliente cliente, PainelFiltro filtro) {
        if (!filtro.recorteAno()) {
            return new Dinheiro(cliente.principal(), cliente.correcao(), cliente.bruto(), cliente.honorarios(), cliente.liquido());
        }
        BigDecimal fracao = cliente.fracao() == null || cliente.fracao().compareTo(BigDecimal.ZERO) == 0
                ? ExcelResumoGeralHelper.PERCENTUAL_HONORARIOS_DEFAULT
                : cliente.fracao();
        BigDecimal honorarios = cliente.bruto().multiply(fracao).setScale(2, RM);
        BigDecimal liquido = cliente.bruto().subtract(honorarios).setScale(2, RM);
        return new Dinheiro(cliente.principal(), cliente.correcao(), cliente.bruto(), honorarios, liquido);
    }

    private Soma somar(List<Cliente> clientes, boolean recorteAno) {
        BigDecimal principal = BigDecimal.ZERO;
        BigDecimal correcao = BigDecimal.ZERO;
        BigDecimal bruto = BigDecimal.ZERO;
        BigDecimal honorarios = BigDecimal.ZERO;
        BigDecimal liquido = BigDecimal.ZERO;
        PainelFiltro filtro = new PainelFiltro(recorteAno ? 0 : null, null, null, null, null, null);
        for (Cliente cliente : clientes) {
            Dinheiro d = valor(cliente, filtro);
            principal = principal.add(d.principal());
            correcao = correcao.add(d.correcao());
            bruto = bruto.add(d.bruto());
            honorarios = honorarios.add(d.honorarios());
            liquido = liquido.add(d.liquido());
        }
        return new Soma(principal, correcao, bruto, honorarios, liquido);
    }

    private static BigDecimal fatia(List<BigDecimal> ordenados, int n, BigDecimal total) {
        if (total.compareTo(BigDecimal.ZERO) == 0 || ordenados.isEmpty()) {
            return BigDecimal.ZERO;
        }
        BigDecimal soma = BigDecimal.ZERO;
        int limite = Math.min(n, ordenados.size());
        for (int i = 0; i < limite; i++) {
            soma = soma.add(ordenados.get(i));
        }
        return soma.divide(total, 4, RM);
    }

    private static String empresaLabel(Cliente cliente) {
        String sigla = cliente.empresaSigla() == null ? "" : cliente.empresaSigla();
        String nome = cliente.empresaNome() == null ? "" : cliente.empresaNome();
        if (!sigla.isBlank() && !nome.isBlank()) {
            return sigla + " — " + nome;
        }
        if (!sigla.isBlank()) {
            return sigla;
        }
        return nome;
    }

    /**
     * O Mongo guarda BigDecimal como texto. $sum desse texto vale zero.
     */
    private static AggregationExpression decimal(String campo) {
        return context -> new Document("$toDecimal", "$" + campo);
    }

    private static BigDecimal dinheiro(Document doc, String campo) {
        Object valor = doc.get(campo);
        if (valor == null) {
            return BigDecimal.ZERO;
        }
        if (valor instanceof Decimal128 decimal) {
            return decimal.bigDecimalValue();
        }
        if (valor instanceof BigDecimal decimal) {
            return decimal;
        }
        try {
            return new BigDecimal(valor.toString());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static long longo(Object valor) {
        if (valor == null) {
            return 0;
        }
        if (valor instanceof Number numero) {
            return numero.longValue();
        }
        try {
            return Long.parseLong(valor.toString());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static int inteiro(Object valor) {
        return (int) longo(valor);
    }

    private static String texto(Object valor) {
        if (valor == null) {
            return "";
        }
        return String.valueOf(valor);
    }

    private static Instant instante(Object valor) {
        if (valor instanceof Instant instant) {
            return instant;
        }
        if (valor instanceof Date date) {
            return date.toInstant();
        }
        return null;
    }

    private static LocalDate data(Object valor) {
        if (valor instanceof LocalDate localDate) {
            return localDate;
        }
        if (valor instanceof Date date) {
            return date.toInstant().atZone(ZoneOffset.UTC).toLocalDate();
        }
        return null;
    }

    private record Cliente(
            String id,
            String nome,
            String cpf,
            String empresaId,
            String empresaSigla,
            String empresaNome,
            BigDecimal fracao,
            boolean validado,
            BigDecimal principal,
            BigDecimal correcao,
            BigDecimal bruto,
            BigDecimal honorarios,
            BigDecimal liquido,
            long anosImpacto,
            Instant calculadoEm,
            LocalDate dataPagamentoSelic) {
    }

    private record Dinheiro(
            BigDecimal principal,
            BigDecimal correcao,
            BigDecimal bruto,
            BigDecimal honorarios,
            BigDecimal liquido) {
    }

    private record Soma(
            BigDecimal principal,
            BigDecimal correcao,
            BigDecimal bruto,
            BigDecimal honorarios,
            BigDecimal liquido) {
    }

    private record AlertaPessoas(long pessoas, List<String> cpfs) {
    }

    private record Recorte(
            PainelEscopo escopo,
            List<Cliente> clientes,
            long pessoas,
            boolean vazio,
            List<String> cpfsAlerta,
            long linhasAntesDoImpacto) {

        static Recorte vazio(PainelEscopo escopo) {
            return new Recorte(escopo, List.of(), 0, true, List.of(), 0);
        }

        static Recorte semLinhas(PainelEscopo escopo, long pessoas) {
            return new Recorte(escopo, List.of(), pessoas, true, List.of(), 0);
        }
    }

    private static final class EmpresaAcum {
        private final String id;
        private final String sigla;
        private final String nome;
        private BigDecimal liquido = BigDecimal.ZERO;
        private long clientes;

        private EmpresaAcum(String id, String sigla, String nome) {
            this.id = id;
            this.sigla = sigla;
            this.nome = nome;
        }
    }
}
