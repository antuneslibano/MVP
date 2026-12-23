package br.com.lojabaterias.data

import br.com.lojabaterias.domain.DateRange
import br.com.lojabaterias.domain.ModelStats
import br.com.lojabaterias.domain.PaymentStats
import br.com.lojabaterias.domain.Periods
import br.com.lojabaterias.domain.ReportCalculator
import java.time.LocalDate
import java.time.ZoneId

enum class FinancePeriod(val label: String) {
    MONTH("Mês"),
    YEAR("Ano"),
    ALL("Tudo"),
}

/** Uma barra do gráfico de evolução (um dia ou um mês). */
data class FinanceBucket(
    val label: String,
    val fullLabel: String,
    val revenue: Long,
    val profit: Long,
)

/** Resultado de uma bateria extra (ganhada) vendida, por modelo. */
data class ExtraModelStats(val model: String, val sold: Int, val saleValue: Long, val profit: Long)

/** Baterias extras: quantas foram vendidas, por quanto e quanto deram de lucro. */
data class ExtrasSummary(
    val received: Int = 0,
    val sold: Int = 0,
    val saleValue: Long = 0,
    /** Custo zero: o lucro é o valor de venda menos a taxa da maquininha. */
    val profit: Long = 0,
    val byModel: List<ExtraModelStats> = emptyList(),
    /** Ganhas que não passaram por venda no app (não entram no estoque). */
    val kept: Int = 0,
    /** Quanto elas valem pelo preço à vista (lucro estimado: custo zero). */
    val keptValue: Long = 0,
) {
    /** Lucro estimado das extras = lucro das que saíram em vendas antigas + valor à vista das outras. */
    val estimated: Long get() = profit + keptValue
}

/** Tudo o que entrou e saiu num período. */
data class FinanceSummary(
    val revenue: Long = 0,
    /** Custo das baterias vendidas (sem o casco). */
    val batteryCost: Long = 0,
    /** Casco cobrado: entra no faturamento e também no custo (serve para repor o casco). */
    val cascoCost: Long = 0,
    val fees: Long = 0,
    val discounts: Long = 0,
    val expenses: Long = 0,
    val salesCount: Int = 0,
    val units: Int = 0,
    val chargesPaid: Long = 0,
    val scrapSold: Long = 0,
    val scrapPurchased: Long = 0,
    val vouchersPaid: Long = 0,
    /** Boletos de notas fiscais pagos no período (não entram no lucro: o custo já sai nas vendas). */
    val supplierPaid: Long = 0,
    /** Retiradas dos sócios no período (divisão do lucro). */
    val withdrawals: Long = 0,
    val withdrawalList: List<Expense> = emptyList(),
    val byPayment: List<PaymentStats> = emptyList(),
    val expensesByCategory: List<Pair<String, Long>> = emptyList(),
    val topModels: List<ModelStats> = emptyList(),
    /** Lucro das extras que saíram em vendas antigas: fica separado, fora do lucro da loja. */
    val extrasProfit: Long = 0,
) {
    /** Lucro das vendas = faturamento − custo − casco − taxas − lucro das extras (separado). */
    val grossProfit: Long get() = revenue - batteryCost - cascoCost - fees - extrasProfit
    /** Lucro líquido = lucro das vendas − despesas. */
    val netProfit: Long get() = grossProfit - expenses
    /** Tudo o que saiu do faturamento (custo, casco, taxas e despesas). */
    val totalOut: Long get() = batteryCost + cascoCost + fees + expenses
    val averageTicket: Long get() = if (salesCount > 0) revenue / salesCount else 0
    /** Margem: quanto sobra (lucro líquido) de cada R$ 100 vendidos. */
    val marginPercent: Int? get() = if (revenue > 0) (netProfit * 100 / revenue).toInt() else null
    /** Resultado geral = lucro líquido + carga recebida + sucatas vendidas − sucatas compradas. */
    val generalResult: Long get() = netProfit + chargesPaid + scrapSold - scrapPurchased

    // ----- Caixa (o dinheiro de verdade que entrou e saiu)
    /** Vendas já sem a taxa da maquininha. */
    val salesCashIn: Long get() = revenue - fees
    val cashIn: Long get() = salesCashIn + chargesPaid + scrapSold
    /** Boletos pagos, despesas, sucatas compradas e vales de casco devolvidos. */
    val cashOut: Long get() = supplierPaid + expenses + scrapPurchased + vouchersPaid
    val cashBeforeWithdrawals: Long get() = cashIn - cashOut
    /** O que ficou na loja depois das retiradas dos sócios. */
    val cashResult: Long get() = cashBeforeWithdrawals - withdrawals
}

data class FinanceReport(
    val period: FinancePeriod = FinancePeriod.MONTH,
    val label: String = "",
    val current: FinanceSummary = FinanceSummary(),
    /** Período anterior (para comparar). Nulo em "Tudo". */
    val previous: FinanceSummary? = null,
    val previousLabel: String = "",
    val buckets: List<FinanceBucket> = emptyList(),
    val extrasPeriod: ExtrasSummary = ExtrasSummary(),
    val extrasAllTime: ExtrasSummary = ExtrasSummary(),
    /** Extras ganhas que não passaram por venda (não ficam no estoque) e quanto valem à vista. */
    val extrasInStock: Int = 0,
    val extrasInStockValue: Long = 0,
    val stockAtCost: Long = 0,
    val stockAtPix: Long = 0,
    val scrapStockValue: Long = 0,
    val toReceive: Long = 0,
    /** Boletos de fornecedor ainda não pagos. */
    val supplierDebt: SupplierDebt = SupplierDebt(),
    val cash: CashPosition = CashPosition(),
    /** Nomes já usados nas retiradas (sugestões). */
    val partners: List<String> = emptyList(),
) {
    companion object {
        private val MONTHS = listOf(
            "Janeiro", "Fevereiro", "Março", "Abril", "Maio", "Junho",
            "Julho", "Agosto", "Setembro", "Outubro", "Novembro", "Dezembro",
        )

        private fun monthName(d: LocalDate) = "${MONTHS[d.monthValue - 1]} de ${d.year}"
        private fun shortMonth(d: LocalDate) = MONTHS[d.monthValue - 1].take(3)

        /** Início do período (mês ou ano) deslocado por [offset]. */
        fun startOf(period: FinancePeriod, today: LocalDate, offset: Int): LocalDate = when (period) {
            FinancePeriod.MONTH -> today.withDayOfMonth(1).plusMonths(offset.toLong())
            FinancePeriod.YEAR -> today.withDayOfYear(1).plusYears(offset.toLong())
            FinancePeriod.ALL -> LocalDate.of(2000, 1, 1)
        }

        fun label(period: FinancePeriod, today: LocalDate, offset: Int): String {
            val start = startOf(period, today, offset)
            return when (period) {
                FinancePeriod.MONTH -> monthName(start)
                FinancePeriod.YEAR -> "Ano de ${start.year}"
                FinancePeriod.ALL -> "Desde o começo"
            }
        }

        fun build(
            period: FinancePeriod,
            offset: Int,
            today: LocalDate,
            allSales: List<SaleWithItems>,
            expenses: List<Expense>,
            scrapMovements: List<ScrapMovement>,
            charges: List<ChargeService>,
            warranties: List<WarrantyClaim>,
            products: List<Product>,
            scrapStock: List<ScrapStock>,
            scrapPrices: Map<Int, Long>,
            zone: ZoneId = ZoneId.systemDefault(),
            invoiceBills: List<InvoiceBill> = emptyList(),
            /** Valor a preço de custo do estoque de cada bateria, pelos lotes. */
            stockValues: Map<Long, Long>? = null,
        ): FinanceReport {
            val sales = allSales.filter { !it.sale.isCanceled }
            val payments = expenses.filter { it.kind == ExpenseKind.PAYMENT }
            fun millis(d: LocalDate) = Periods.toMillis(d, zone)
            fun rangeOf(p: FinancePeriod, off: Int): DateRange = when (p) {
                FinancePeriod.MONTH -> startOf(p, today, off).let { DateRange(millis(it), millis(it.plusMonths(1))) }
                FinancePeriod.YEAR -> startOf(p, today, off).let { DateRange(millis(it), millis(it.plusYears(1))) }
                FinancePeriod.ALL -> DateRange(Long.MIN_VALUE, Long.MAX_VALUE)
            }
            val withdrawals = expenses.filter { it.kind == ExpenseKind.WITHDRAWAL }
            val extras = warranties.filter { it.isExtra }
            val extrasBySale = extrasProfitBySale(extras, sales)
            fun summary(range: DateRange) = summarize(range, sales, payments, scrapMovements, charges, invoiceBills, withdrawals, extrasBySale)

            val range = rangeOf(period, offset)
            val start = startOf(period, today, offset)

            // Evolução: dia a dia no mês, mês a mês no ano, últimos 12 meses em "Tudo".
            val buckets = when (period) {
                FinancePeriod.MONTH -> (0 until start.lengthOfMonth()).map { i ->
                    val d = start.plusDays(i.toLong())
                    val r = DateRange(millis(d), millis(d.plusDays(1)))
                    val s = sales.filter { it.sale.dateTime in r }
                    FinanceBucket(
                        label = d.dayOfMonth.toString(),
                        fullLabel = "Dia ${Periods.DATE.format(d)}",
                        revenue = s.sumOf { it.sale.finalAmount },
                        profit = s.sumOf { it.sale.finalAmount - it.sale.totalCost - it.sale.cardFee - (extrasBySale[it.sale.id] ?: 0) },
                    )
                }
                FinancePeriod.YEAR, FinancePeriod.ALL -> {
                    val first = if (period == FinancePeriod.YEAR) start else today.withDayOfMonth(1).minusMonths(11)
                    (0 until 12).map { i ->
                        val m = first.plusMonths(i.toLong())
                        val s = summary(DateRange(millis(m), millis(m.plusMonths(1))))
                        FinanceBucket(
                            label = if (period == FinancePeriod.ALL && m.monthValue == 1) "${shortMonth(m)}/${m.year % 100}" else shortMonth(m),
                            fullLabel = monthName(m),
                            revenue = s.revenue,
                            profit = s.netProfit,
                        )
                    }
                }
            }

            val pixById = products.associate { it.id to it.pricePix }
            val kept = extras.filter { it.saleId == null }

            return FinanceReport(
                period = period,
                label = label(period, today, offset),
                current = summary(range),
                previous = if (period == FinancePeriod.ALL) null else summary(rangeOf(period, offset - 1)),
                previousLabel = when (period) {
                    FinancePeriod.MONTH -> MONTHS[start.minusMonths(1).monthValue - 1].lowercase()
                    FinancePeriod.YEAR -> start.minusYears(1).year.toString()
                    FinancePeriod.ALL -> ""
                },
                buckets = buckets,
                extrasPeriod = extrasSummary(extras, sales, range, pixById),
                extrasAllTime = extrasSummary(extras, sales, DateRange(Long.MIN_VALUE, Long.MAX_VALUE), pixById),
                extrasInStock = kept.size,
                extrasInStockValue = kept.sumOf { w -> w.returnedProductId?.let { pixById[it] } ?: 0L },
                stockAtCost = stockValues?.values?.sum() ?: products.sumOf { (it.cost * it.stock).coerceAtLeast(0) },
                stockAtPix = products.sumOf { (it.pricePix * it.stock).coerceAtLeast(0) },
                scrapStockValue = scrapStock.sumOf { (scrapPrices[it.amperage] ?: 0L) * it.quantity.coerceAtLeast(0) },
                toReceive = charges.filter { !it.paid }.sumOf { it.price },
                supplierDebt = SupplierDebt.from(invoiceBills, today, zone),
                cash = cashPosition(expenses, invoiceBills, today, zone) { r -> summary(r) },
                partners = withdrawals.sortedByDescending { it.date }.map { it.category }.distinct(),
            )
        }

        /**
         * Caixa agora = saldo inicial + tudo o que entrou − tudo o que saiu desde a data do saldo inicial.
         * Pode retirar = caixa − boletos vencidos e dos próximos 30 dias.
         */
        internal fun cashPosition(
            expenses: List<Expense>,
            invoiceBills: List<InvoiceBill>,
            today: LocalDate,
            zone: ZoneId,
            summary: (DateRange) -> FinanceSummary,
        ): CashPosition {
            val opening = expenses.filter { it.kind == ExpenseKind.OPENING }.maxByOrNull { it.updatedAt }
            val from = opening?.date ?: Long.MIN_VALUE
            val flow = summary(DateRange(from, Long.MAX_VALUE))
            val limit = Periods.toMillis(today.plusDays(31), zone)
            val upcoming = invoiceBills.filter { !it.isPaid && it.dueDate < limit }
            return CashPosition(
                hasOpening = opening != null,
                openingAmount = opening?.amount ?: 0,
                openingDate = opening?.date,
                now = (opening?.amount ?: 0) + flow.cashResult,
                upcomingBills = upcoming.sumOf { it.amount },
                upcomingBillsCount = upcoming.size,
            )
        }

        internal fun summarize(
            range: DateRange,
            activeSales: List<SaleWithItems>,
            expensePayments: List<Expense>,
            scrapMovements: List<ScrapMovement>,
            charges: List<ChargeService>,
            invoiceBills: List<InvoiceBill> = emptyList(),
            withdrawals: List<Expense> = emptyList(),
            /** Lucro das extras de cada venda antiga (fica fora do lucro da loja). */
            extrasBySale: Map<Long, Long> = emptyMap(),
        ): FinanceSummary {
            val sales = activeSales.filter { it.sale.dateTime in range }
            val report = ReportCalculator.build(sales.map { StoreRepository.toReportSale(it, extrasBySale[it.sale.id] ?: 0) })
            val casco = sales.sumOf { it.sale.scrapCharge }
            val exp = expensePayments.filter { it.date in range }
            val scrap = ScrapPeriodSummary.from(emptyList(), scrapMovements.filter { it.dateTime in range })
            return FinanceSummary(
                revenue = report.revenue,
                batteryCost = report.cost - casco,
                cascoCost = casco,
                fees = report.fees,
                discounts = sales.sumOf { it.sale.discount },
                expenses = exp.sumOf { it.amount },
                salesCount = report.salesCount,
                units = report.unitsSold,
                chargesPaid = charges.filter { it.paid && (it.paidAt ?: it.receivedAt) in range }.sumOf { it.price },
                scrapSold = scrap.soldAmount,
                scrapPurchased = scrap.purchasedAmount,
                vouchersPaid = scrap.voucherPaidAmount,
                supplierPaid = invoiceBills.filter { it.paidAt != null && it.paidAt in range }.sumOf { it.amount },
                withdrawals = withdrawals.filter { it.date in range }.sumOf { it.amount },
                withdrawalList = withdrawals.filter { it.date in range }.sortedByDescending { it.date },
                byPayment = report.byPayment,
                expensesByCategory = exp.groupBy { it.category }
                    .map { (c, l) -> c to l.sumOf { it.amount } }
                    .sortedByDescending { it.second },
                topModels = report.topByProfit,
                extrasProfit = report.extrasProfit,
            )
        }

        /** Parte de uma venda antiga que coube às extras (custo zero) que saíram nela. */
        private data class ExtraShare(val saleId: Long, val dateTime: Long, val model: String, val count: Int, val value: Long, val profit: Long)

        /**
         * Extras que saíram em vendas antigas (antes, elas entravam no estoque): o valor é a parte da venda
         * (sem o casco) que cabe a cada extra; o lucro é esse valor menos a parte da taxa da maquininha.
         */
        private fun extraShares(extras: List<WarrantyClaim>, activeSales: List<SaleWithItems>): List<ExtraShare> {
            val salesById = activeSales.associateBy { it.sale.id }
            val out = mutableListOf<ExtraShare>()
            for ((saleId, claims) in extras.filter { it.isExtra && it.saleId != null }.groupBy { it.saleId!! }) {
                val s = salesById[saleId] ?: continue
                for ((productId, list) in claims.groupBy { it.returnedProductId }) {
                    val item = s.items.firstOrNull { it.productId == productId } ?: s.items.firstOrNull() ?: continue
                    if (item.quantity <= 0) continue
                    val base = s.sale.finalAmount - s.sale.scrapCharge
                    val subtotals = s.items.sumOf { it.subtotal }
                    val itemRevenue = if (s.items.size == 1 || subtotals == 0L) base else base * item.subtotal / subtotals
                    val n = list.size.coerceAtMost(item.quantity)
                    val value = itemRevenue * n / item.quantity
                    val fee = if (s.sale.finalAmount > 0) s.sale.cardFee * value / s.sale.finalAmount else 0
                    out += ExtraShare(saleId, s.sale.dateTime, item.modelSnapshot, n, value, value - fee)
                }
            }
            return out
        }

        /** Lucro das extras em cada venda antiga (saleId → lucro): fica fora do lucro da loja. */
        fun extrasProfitBySale(extras: List<WarrantyClaim>, activeSales: List<SaleWithItems>): Map<Long, Long> =
            extraShares(extras, activeSales).groupBy { it.saleId }.mapValues { (_, l) -> l.sumOf { it.profit } }

        /**
         * Extras do período, separadas do lucro da loja: as que saíram em vendas antigas (lucro real)
         * e as ganhas no período que não passaram por venda (lucro estimado pelo preço à vista, [pixById]).
         */
        internal fun extrasSummary(
            extras: List<WarrantyClaim>,
            activeSales: List<SaleWithItems>,
            range: DateRange,
            pixById: Map<Long, Long> = emptyMap(),
        ): ExtrasSummary {
            val perModel = LinkedHashMap<String, ExtraModelStats>()
            for (sh in extraShares(extras, activeSales).filter { it.dateTime in range }) {
                val old = perModel[sh.model] ?: ExtraModelStats(sh.model, 0, 0, 0)
                perModel[sh.model] = old.copy(sold = old.sold + sh.count, saleValue = old.saleValue + sh.value, profit = old.profit + sh.profit)
            }
            val models = perModel.values.sortedByDescending { it.profit }
            val kept = extras.filter { it.isExtra && it.saleId == null && it.createdAt in range }
            return ExtrasSummary(
                received = extras.count { it.isExtra && it.createdAt in range },
                sold = models.sumOf { it.sold },
                saleValue = models.sumOf { it.saleValue },
                profit = models.sumOf { it.profit },
                byModel = models,
                kept = kept.size,
                keptValue = kept.sumOf { w -> w.returnedProductId?.let { pixById[it] } ?: 0L },
            )
        }
    }
}

/** Dinheiro da loja agora (gaveta + banco) e quanto dá para retirar sem faltar para os compromissos. */
data class CashPosition(
    val hasOpening: Boolean = false,
    val openingAmount: Long = 0,
    val openingDate: Long? = null,
    /** Quanto deveria ter em caixa agora, pelas contas do app. */
    val now: Long = 0,
    /** Boletos vencidos e que vencem nos próximos 30 dias. */
    val upcomingBills: Long = 0,
    val upcomingBillsCount: Int = 0,
) {
    /** Positivo: pode retirar; negativo: falta dinheiro para os compromissos. */
    val safeToWithdraw: Long get() = now - upcomingBills
}
