package br.com.verticelabs.pdfprocessor.infrastructure.pdf;

import br.com.verticelabs.pdfprocessor.domain.model.DocumentType;
import br.com.verticelabs.pdfprocessor.domain.model.InformeRendimentosData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("Informe de Rendimentos — total dos rendimentos tributáveis (CAIXA e FUNCEF)")
class InformeRendimentosTributaveisExtractorTest {

    private final InformeRendimentosFuncefExtractor extractor = new InformeRendimentosFuncefExtractor();
    private final DocumentTypeDetectionServiceImpl typeDetection = new DocumentTypeDetectionServiceImpl();

    private static final String FUNCEF_2019 = """
            1. FONTE PAGADORA PESSOA JURÍDICA OU PESSOA FÍSICA
            CNPJ Telefone
            00.436.923/0001-90 0800 706 9000
            Razão Social
            FUNDAÇÃO DOS ECONOMIÁRIOS FEDERAIS
            2. PESSOA FÍSICA BENEFICIÁRIO DOS RENDIMENTOS
            Ano Calendário CPF NOME COMPLETO
            2019 195.912.505-25 LEONIDIO VAZ FILHO
            NATUREZA DO RENDIMENTO
            Benefícios / Resgates de Entidade de Previdência Privada
            3. RENDIMENTOS TRIBUTÁVEIS, DEDUÇÕES E IMPOSTO FONTE PAGADORA TOTAL
            DE RENDA FUNCEF INSS
            01. Total dos Rendimentos Tributáveis 119.981,55 119.981,55
            02. Contribuição Previdência Privada 24.168,11 24.168,11
            6. RENDIMENTOS RECEBIDOS ACUMULADAMENTE
            01. Total dos rendimentos tributáveis (Inclusive décimo terceiro salário)
            7. INFORMAÇÕES COMPLEMENTARES
            Proc.Jud. 1007809-57.2017.4.01.3300 - 03/06/2018 - 10 - CIVEL BA - Contr. Extr.: 23.359,55 - IRRF : 6.423,85 - Contr. Extr. 13º : 1.949,54
            - IRRF 13º : 536,12
            8. RESPONSÁVEL PELAS INFORMAÇÕES
            COMPROVANTE DE RENDIMENTOS PAGOS E DE RETENÇÃO DE IMPOSTO DE RENDA NA
            FONTE
            """;

    private static final String CAIXA_2016 = """
            Ano Base: 2016
            COMPROVANTE DE RENDIMENTOS PAGOS E DE RETENÇÃO DE IMPOSTO SOBRE A RENDA
            RETIDO NA FONTE
            1 - FONTE PAGADORA PESSOA JURÍDICA
            CNPJ: 00.360.305/0001-04 \tCAIXA ECONÔMICA FEDERAL
            2 - PESSOA FÍSICA BENEFICIÁRIA DOS RENDIMENTOS
            Matricula \tNome Empregado \tCPF
            566275 - 7 LEONIDIO VAZ FILHO \t195.912.505-25
            3 - RENDIMENTOS TRIBUTÁVEIS, DEDUÇÕES E IMPOSTO SOBRE A RENDA RETIDO NA FONTE \tVALORES EM REAIS
            Total dos rendimentos (inclusive férias) \t239.558,62
            Contribuição previdenciária oficial \t6.850,56
            6 - RENDIMENTOS RECEBIDOS ACUMULADAMENTE (RRA)
            Total dos rendimentos tributáveis (inclusive férias e décimo terceiro salário) \t0,00
            7 - INFORMAÇÕES COMPLEMENTARES \tVALORES EM REAIS
            *O valor informado no campo 3, linha 3, refere-se a contribuições à Entidade de Previdência Privada
            Fundacao dos Economiarios Federais - FUNCEF, CNPJ 00.436.923/0001-90
            8 - RESPONSÁVEL PELAS INFORMAÇÕES
            Quadro 3 - RENDIMENTOS TRIBUTÁVEIS, DEDUÇÕES E IMPOSTO SOBRE A RENDA RETIDO NA FONTE
            Total dos rendimentos (inclusive férias)
            """;

    @Test
    void funcefExtraiTotalDosRendimentosTributaveis() {
        InformeRendimentosData data = extractor.extract(FUNCEF_2019);
        assertEquals("2019", data.getAnoCalendario());
        assertEquals(0, new BigDecimal("119981.55").compareTo(data.getRendimentosTributaveis()));
        assertEquals(1, data.getInformacoesComplementares().size());
    }

    private static final String FUNCEF_2021 = """
            1. FONTE PAGADORA PESSOA JURÍDICA OU PESSOA FÍSICA
            CNPJ Exercício Ano-Calendário
            00.436.923/0001-90 2022 2021
            Razão Social Telefone
            FUNDAÇÃO DOS ECONOMIÁRIOS FEDERAIS 0800 706 9000
            2. PESSOA FÍSICA BENEFICIÁRIO DOS RENDIMENTOS
            CPF NOME COMPLETO
            195.912.505-25 LEONIDIO VAZ FILHO
            NATUREZA DO RENDIMENTO
            Benefícios / Resgates de Entidade de Previdência Privada
            3. RENDIMENTOS TRIBUTÁVEIS, DEDUÇÕES E IMPOSTO FONTE PAGADORA Valores em Reais
            SOBRE A RENDA RETIDO NA FONTE (IRPF) FUNCEF INSS
            01. Total dos Rendimentos Tributáveis 131.974,92 131.974,92
            02. Contribuição Previdência Privada 26.236,68 26.236,68
            7. INFORMAÇÕES COMPLEMENTARES
            Processo Judicial 1007809-57.2017.4.01.3300 - 03/06/2018 - 10 - CIVEL BA - Contribuição Extraordinária: R$ 25.444,80 - IRRF (depósito
            judicial): R$ 6.997,29 - Contribuição Extraordinária 13º: R$ 2.117,10 - IRRF 13º (depósito judicial): R$ 582,20
            Contribuição Previdência Privada: R$ 791,88
            8. RESPONSÁVEL PELAS INFORMAÇÕES
            """;

    @Test
    void funcef2021ExtraiAnoCalendarioRendimentosESecao7PorExtenso() {
        InformeRendimentosData data = extractor.extract(FUNCEF_2021);
        assertEquals("2021", data.getAnoCalendario());
        assertEquals(0, new BigDecimal("131974.92").compareTo(data.getRendimentosTributaveis()));
        assertEquals(1, data.getInformacoesComplementares().size());
        var info = data.getInformacoesComplementares().get(0);
        assertEquals("1007809-57.2017.4.01.3300", info.getNumeroProcesso());
        assertEquals(0, new BigDecimal("25444.80").compareTo(info.getContrExtr()));
        assertEquals(0, new BigDecimal("6997.29").compareTo(info.getIrrf()));
        assertEquals(0, new BigDecimal("2117.10").compareTo(info.getContrExtr13()));
        assertEquals(0, new BigDecimal("582.20").compareTo(info.getIrrf13()));
    }

    @Test
    void caixaExtraiAnoBaseRazaoERendimentos() {
        assertEquals(DocumentType.INFORME_RENDIMENTOS, typeDetection.detectType(CAIXA_2016).block());
        InformeRendimentosData data = extractor.extract(CAIXA_2016);
        assertEquals("2016", data.getAnoCalendario());
        assertEquals("00.360.305/0001-04", data.getCnpjFontePagadora());
        assertEquals("CAIXA ECONOMICA FEDERAL", data.getRazaoSocialFontePagadora());
        assertEquals(0, new BigDecimal("239558.62").compareTo(data.getRendimentosTributaveis()));
    }
}
