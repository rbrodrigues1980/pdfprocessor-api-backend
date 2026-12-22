package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.application.incometax.AjusteSimulacaoIrpf;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrDoacoesDeducaoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;
import br.com.verticelabs.pdfprocessor.domain.model.IrParametrosAnuais;
import br.com.verticelabs.pdfprocessor.domain.model.IrTabelaTributacao;
import br.com.verticelabs.pdfprocessor.domain.model.IrpfDeclaracaoData;
import br.com.verticelabs.pdfprocessor.domain.model.Person;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AjusteSimulacaoIrpfExcelTest {

    @Test
    void bloco2MostraLinhaVermelhaEBloco1Nao() throws Exception {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2019")
                .exercicio("2020")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .impostoRetidoFonteTitular(new BigDecimal("18127.98"))
                .impostoPagoTotal(new BigDecimal("18127.98"))
                .ajusteSimulacaoRendimentosPjTitular(new BigDecimal("120000.00"))
                .ajusteSimulacaoImpostoDepositoJudicialCivel(new BigDecimal("6423.85"))
                .build();

        IrSimuladorMotorService motor = ExcelResumoGeralTestSupport.novoMotor();
        ExcelIrpfSimulacaoMapper mapper = ExcelResumoGeralTestSupport.novoMapper();
        ExcelIrpfDeducoesResumoHelper deducoes = ExcelResumoGeralTestSupport.novasDeducoes(motor);
        ExcelResumoGeralHelper resumo = ExcelResumoGeralTestSupport.novoResumoHelper(motor, mapper);
        ConsolidationExcelServiceImpl service = novoService(motor, mapper, deducoes, resumo);

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet entregue = workbook.createSheet("entregue");
            Sheet simulacao = workbook.createSheet("simulacao");
            Person person = Person.builder().nome("LEONIDIO").cpf("19591250525").build();

            IrParametrosAnuais params = IrParametrosAnuais.builder()
                    .deducaoDependente(new BigDecimal("2275.08"))
                    .limiteInstrucao(new BigDecimal("3561.50"))
                    .limiteDescontoSimplificado(new BigDecimal("16754.34"))
                    .build();
            Map<String, List<IrTabelaTributacao>> tabelas = Map.of("2019", List.of(IrTabelaTributacao.builder()
                    .anoCalendario(2019)
                    .tipoIncidencia("ANUAL")
                    .faixa(1)
                    .limiteInferior(BigDecimal.ZERO)
                    .aliquota(BigDecimal.ZERO)
                    .deducao(BigDecimal.ZERO)
                    .descricao("Isento")
                    .build()));
            Map<String, IrParametrosAnuais> parametros = Map.of("2019", params);

            invocar(service, "addBlocoConformeDeclaracaoCompleta",
                    entregue, person, "2019", data, null, tabelas, parametros, 0,
                    style(workbook), style(workbook), style(workbook), style(workbook),
                    style(workbook), style(workbook), style(workbook), style(workbook));
            invocar(service, "addBlocoSimulacaoCompletaPlanilha",
                    simulacao, person, "2019", data, BigDecimal.ZERO, null,
                    tabelas, parametros, 0,
                    style(workbook), style(workbook), style(workbook), style(workbook),
                    style(workbook), style(workbook), style(workbook), style(workbook), style(workbook));

            Set<String> textosEntregue = textos(entregue);
            Set<String> textosSimulacao = textos(simulacao);

            assertFalse(textosEntregue.contains(AjusteSimulacaoIrpf.ROTULO_IMPOSTO_DEPOSITO), textosEntregue::toString);
            assertTrue(contemNumero(textosEntregue, "100000"), textosEntregue::toString);
            assertFalse(contemNumero(textosEntregue, "120000"), textosEntregue::toString);

            assertTrue(textosSimulacao.contains(AjusteSimulacaoIrpf.ROTULO_IMPOSTO_DEPOSITO), textosSimulacao::toString);
            assertTrue(contemNumero(textosSimulacao, "6423.85"), textosSimulacao::toString);
            assertTrue(contemNumero(textosSimulacao, "24551.83"), textosSimulacao::toString);
            assertTrue(contemNumero(textosSimulacao, "120000"), textosSimulacao::toString);
        }
    }

    @Test
    void bloco2UsaOverrideDeDependentesNasLinhasBaseETotal() throws Exception {
        String semOverride = textosBloco2(null);
        // PDF capturou 11.375,40; sem override a simulação mantém o valor
        assertTrue(temValor(semOverride, "11375.40"), semOverride);
        assertTrue(temValor(semOverride, "88624.60"), semOverride);

        String comZero = textosBloco2(BigDecimal.ZERO.setScale(2));
        assertFalse(temValor(comZero, "11375.40"), comZero);
        assertTrue(temValor(comZero, "100000.00"), comZero);

        String comValor = textosBloco2(new BigDecimal("4550.16"));
        assertFalse(temValor(comValor, "11375.40"), comValor);
        assertTrue(temValor(comValor, "4550.16"), comValor);
        assertTrue(temValor(comValor, "95449.84"), comValor);
    }

    @Test
    void blocoSimplificadoNaoDeduzIncentivoIvone2017() throws Exception {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2017")
                .exercicio("2018")
                .tipoTributacao("SIMPLIFICADO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("156787.87"))
                .rendimentosTributaveisTotal(new BigDecimal("156787.87"))
                .descontoSimplificado(new BigDecimal("16754.34"))
                .deducaoIncentivo(new BigDecimal("600.00"))
                .impostoSobreRRA(new BigDecimal("8296.31"))
                .impostoRetidoFonteTitular(new BigDecimal("18620.10"))
                .impostoRetidoRRA(new BigDecimal("6748.03"))
                .build();

        IrSimuladorMotorService motor = ExcelResumoGeralTestSupport.novoMotor();
        ExcelIrpfSimulacaoMapper mapper = ExcelResumoGeralTestSupport.novoMapper();
        ConsolidationExcelServiceImpl service = novoService(motor, mapper,
                ExcelResumoGeralTestSupport.novasDeducoes(motor),
                ExcelResumoGeralTestSupport.novoResumoHelper(motor, mapper));

        IrParametrosAnuais params = IrParametrosAnuais.builder()
                .deducaoDependente(new BigDecimal("2275.08"))
                .limiteInstrucao(new BigDecimal("3561.50"))
                .limiteDescontoSimplificado(new BigDecimal("16754.34"))
                .build();
        Map<String, List<IrTabelaTributacao>> tabelas = Map.of("2017", List.of(
                IrTabelaTributacao.builder().anoCalendario(2017).tipoIncidencia("ANUAL").faixa(1)
                        .limiteInferior(BigDecimal.ZERO).limiteSuperior(new BigDecimal("55976.16"))
                        .aliquota(BigDecimal.ZERO).deducao(BigDecimal.ZERO).build(),
                IrTabelaTributacao.builder().anoCalendario(2017).tipoIncidencia("ANUAL").faixa(2)
                        .limiteInferior(new BigDecimal("55976.17")).limiteSuperior(null)
                        .aliquota(new BigDecimal("0.275")).deducao(new BigDecimal("10432.32")).build()));

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("entregue");
            Person person = Person.builder().nome("IVONE").cpf("49192957668").build();
            invocar(service, "addBlocoConformeDeclaracaoSimplificada",
                    sheet, person, "2017", data, null, tabelas, Map.of("2017", params), 0,
                    style(workbook), style(workbook), style(workbook), style(workbook),
                    style(workbook), style(workbook), style(workbook), style(workbook));
            String linhas = String.join("\n", textos(sheet));
            assertTrue(temValor(linhas, "28076.90"), linhas);
            assertTrue(temValor(linhas, "36373.21"), linhas);
            assertTrue(temValor(linhas, "11005.08"), linhas);
            assertFalse(temValor(linhas, "35773.21"), linhas);
            assertFalse(temValor(linhas, "10405.08"), linhas);
        }
    }

    private static boolean temValor(String linhas, String valor) {
        BigDecimal alvo = new BigDecimal(valor);
        for (String linha : linhas.split("\n")) {
            String t = linha.replace("\u00a0", "").trim();
            if (t.isEmpty()) {
                continue;
            }
            try {
                if (new BigDecimal(t).compareTo(alvo) == 0) {
                    return true;
                }
            } catch (NumberFormatException ignorada) {
                // texto não numérico
            }
        }
        return false;
    }

    /** Gera o bloco 2 e devolve os textos das células, um por linha. */
    private String textosBloco2(BigDecimal overrideDependentes) throws Exception {
        IrpfDeclaracaoData data = IrpfDeclaracaoData.builder()
                .anoCalendario("2019")
                .exercicio("2020")
                .tipoTributacao("COMPLETO")
                .rendimentosTributaveisTitularPJ(new BigDecimal("100000.00"))
                .rendimentosTributaveisTotal(new BigDecimal("100000.00"))
                .deducaoDependentes(new BigDecimal("11375.40"))
                .impostoRetidoFonteTitular(new BigDecimal("1000.00"))
                .build();
        if (overrideDependentes != null) {
            Map<br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf, BigDecimal> campos =
                    new java.util.EnumMap<>(br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf.class);
            campos.put(br.com.verticelabs.pdfprocessor.domain.model.CampoAjusteIrpf.DEDUCAO_DEPENDENTES,
                    overrideDependentes);
            br.com.verticelabs.pdfprocessor.application.incometax.AjusteManualIrpfResolver.salvarLote(
                    data, br.com.verticelabs.pdfprocessor.domain.model.DestinoAjusteIrpf.SIMULACAO, campos);
        }

        IrSimuladorMotorService motor = ExcelResumoGeralTestSupport.novoMotor();
        ExcelIrpfSimulacaoMapper mapper = ExcelResumoGeralTestSupport.novoMapper();
        ExcelIrpfDeducoesResumoHelper deducoes = ExcelResumoGeralTestSupport.novasDeducoes(motor);
        ExcelResumoGeralHelper resumo = ExcelResumoGeralTestSupport.novoResumoHelper(motor, mapper);
        ConsolidationExcelServiceImpl service = novoService(motor, mapper, deducoes, resumo);

        IrParametrosAnuais params = IrParametrosAnuais.builder()
                .deducaoDependente(new BigDecimal("2275.08"))
                .limiteInstrucao(new BigDecimal("3561.50"))
                .limiteDescontoSimplificado(new BigDecimal("16754.34"))
                .build();
        Map<String, List<IrTabelaTributacao>> tabelas = Map.of("2019", List.of(
                IrTabelaTributacao.builder().anoCalendario(2019).tipoIncidencia("ANUAL").faixa(1)
                        .limiteInferior(BigDecimal.ZERO).limiteSuperior(new BigDecimal("22847.76"))
                        .aliquota(BigDecimal.ZERO).deducao(BigDecimal.ZERO).build(),
                IrTabelaTributacao.builder().anoCalendario(2019).tipoIncidencia("ANUAL").faixa(2)
                        .limiteInferior(new BigDecimal("22847.77")).limiteSuperior(null)
                        .aliquota(new BigDecimal("0.275")).deducao(new BigDecimal("10432.32")).build()));
        Map<String, IrParametrosAnuais> parametros = Map.of("2019", params);

        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet simulacao = workbook.createSheet("simulacao");
            Person person = Person.builder().nome("MARIA").cpf("08052042534").build();
            invocar(service, "addBlocoSimulacaoCompletaPlanilha",
                    simulacao, person, "2019", data, BigDecimal.ZERO, null,
                    tabelas, parametros, 0,
                    style(workbook), style(workbook), style(workbook), style(workbook),
                    style(workbook), style(workbook), style(workbook), style(workbook), style(workbook));
            return String.join("\n", textos(simulacao));
        }
    }

    private static org.apache.poi.ss.usermodel.CellStyle style(XSSFWorkbook workbook) {
        return workbook.createCellStyle();
    }

    private static ConsolidationExcelServiceImpl novoService(
            IrSimuladorMotorService motor,
            ExcelIrpfSimulacaoMapper mapper,
            ExcelIrpfDeducoesResumoHelper deducoes,
            ExcelResumoGeralHelper resumo) throws Exception {
        Constructor<?> ctor = ConsolidationExcelServiceImpl.class.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object[] args = new Object[ctor.getParameterCount()];
        Class<?>[] tipos = ctor.getParameterTypes();
        for (int i = 0; i < tipos.length; i++) {
            if (tipos[i].equals(IrCalculoProgressivoService.class)) {
                args[i] = new IrCalculoProgressivoService();
            } else if (tipos[i].equals(IrSimuladorMotorService.class)) {
                args[i] = motor;
            } else if (tipos[i].equals(ExcelIrpfSimulacaoMapper.class)) {
                args[i] = mapper;
            } else if (tipos[i].equals(ExcelIrpfDeducoesResumoHelper.class)) {
                args[i] = deducoes;
            } else if (tipos[i].equals(ExcelResumoGeralHelper.class)) {
                args[i] = resumo;
            } else if (tipos[i].equals(br.com.verticelabs.pdfprocessor.application.incometax.IrpfResultadoPorDestinoCalculator.class)) {
                args[i] = ExcelResumoGeralTestSupport.novoCalculator(motor, mapper);
            }
        }
        return (ConsolidationExcelServiceImpl) ctor.newInstance(args);
    }

    private static void invocar(Object alvo, String nome, Object... args) throws Exception {
        Method metodo = null;
        for (Method candidato : alvo.getClass().getDeclaredMethods()) {
            if (candidato.getName().equals(nome) && candidato.getParameterCount() == args.length) {
                metodo = candidato;
                break;
            }
        }
        if (metodo == null) {
            throw new NoSuchMethodException(nome);
        }
        metodo.setAccessible(true);
        try {
            metodo.invoke(alvo, args);
        } catch (java.lang.reflect.InvocationTargetException ex) {
            if (ex.getCause() instanceof Exception causa) {
                throw causa;
            }
            throw ex;
        }
    }

    private static boolean contemNumero(Set<String> textos, String numero) {
        String digitos = numero.replace(".", "");
        return textos.stream().anyMatch(texto -> {
            String soDigitos = texto.replaceAll("[^0-9]", "");
            return soDigitos.equals(digitos) || soDigitos.equals(digitos + "00");
        });
    }

    private static Set<String> textos(Sheet sheet) {
        DataFormatter formatter = new DataFormatter();
        Set<String> textos = new HashSet<>();
        for (Row row : sheet) {
            for (Cell cell : row) {
                String texto = formatter.formatCellValue(cell);
                if (texto != null && !texto.isBlank()) {
                    textos.add(texto.replace("\u00a0", "").replace(".", "").replace(",", ".").trim());
                    textos.add(formatter.formatCellValue(cell).trim());
                }
            }
        }
        return textos;
    }
}

