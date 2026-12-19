package br.com.verticelabs.pdfprocessor.infrastructure.excel;

import br.com.verticelabs.pdfprocessor.application.incometax.IrpfResultadoPorDestinoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrCalculoProgressivoService;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrDoacoesDeducaoCalculator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrPagamentosDeducaoAggregator;
import br.com.verticelabs.pdfprocessor.application.tributacao.IrSimuladorMotorService;

public final class ExcelResumoGeralTestSupport {

    private ExcelResumoGeralTestSupport() {
    }

    static IrSimuladorMotorService novoMotor() {
        return new IrSimuladorMotorService(new IrCalculoProgressivoService(), new IrDoacoesDeducaoCalculator());
    }

    static ExcelIrpfSimulacaoMapper novoMapper() {
        return new ExcelIrpfSimulacaoMapper(new IrPagamentosDeducaoAggregator());
    }

    static ExcelIrpfDeducoesResumoHelper novasDeducoes(IrSimuladorMotorService motor) {
        return new ExcelIrpfDeducoesResumoHelper(motor, new IrPagamentosDeducaoAggregator());
    }

    static IrpfResultadoPorDestinoCalculator novoCalculator(
            IrSimuladorMotorService motor,
            ExcelIrpfSimulacaoMapper mapper) {
        return new IrpfResultadoPorDestinoCalculator(
                motor, new IrCalculoProgressivoService(), mapper, novasDeducoes(motor));
    }

    public static ExcelResumoGeralHelper novoResumoHelper() {
        IrSimuladorMotorService motor = novoMotor();
        ExcelIrpfSimulacaoMapper mapper = novoMapper();
        return new ExcelResumoGeralHelper(novoCalculator(motor, mapper));
    }

    static ExcelResumoGeralHelper novoResumoHelper(
            IrSimuladorMotorService motor,
            ExcelIrpfSimulacaoMapper mapper) {
        return new ExcelResumoGeralHelper(novoCalculator(motor, mapper));
    }
}
