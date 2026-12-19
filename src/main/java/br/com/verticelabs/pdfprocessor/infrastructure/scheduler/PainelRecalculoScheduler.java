package br.com.verticelabs.pdfprocessor.infrastructure.scheduler;

import br.com.verticelabs.pdfprocessor.application.painel.PainelRecalculoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Recalcula a carteira de madrugada para o painel abrir de manhã com o estudo da noite.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PainelRecalculoScheduler {

    private final PainelRecalculoService painelRecalculoService;

    @Scheduled(cron = "0 0 0 * * *", zone = "America/Sao_Paulo")
    public void recalcularCarteira() {
        log.info("Painel: recálculo da carteira à meia-noite");
        painelRecalculoService.iniciarAgendado();
    }
}
