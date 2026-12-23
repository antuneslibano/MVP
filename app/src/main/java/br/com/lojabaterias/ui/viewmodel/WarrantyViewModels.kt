package br.com.lojabaterias.ui.viewmodel

import androidx.lifecycle.viewModelScope
import br.com.lojabaterias.data.ModelCount
import br.com.lojabaterias.data.Product
import br.com.lojabaterias.data.StoreRepository
import br.com.lojabaterias.data.WarrantyClaim
import br.com.lojabaterias.data.VITOR_DEFAULT_COST
import br.com.lojabaterias.data.WarrantyPeriodSummary
import br.com.lojabaterias.data.WarrantyStatus
import br.com.lojabaterias.domain.Money
import br.com.lojabaterias.domain.PeriodType
import br.com.lojabaterias.domain.Periods
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class WarrantyTab(val label: String, val status: String) {
    EXCHANGES("Garantias", WarrantyStatus.EXCHANGE),
    EXTRAS("Extras", WarrantyStatus.EXTRA),
    VITOR("Vitor", WarrantyStatus.VITOR),
}

data class WarrantiesState(
    val tab: WarrantyTab = WarrantyTab.EXCHANGES,
    /** 0 = mês atual, -1 = mês passado... */
    val monthOffset: Int = 0,
    val monthLabel: String = "",
    /** Quantidade por modelo no mês (da aba escolhida). */
    val byModel: List<ModelCount> = emptyList(),
    /** Registros do mês (da aba escolhida), mais recentes primeiro. */
    val list: List<WarrantyClaim> = emptyList(),
    /** Os mesmos registros agrupados por modelo e dia (ex.: 2× BE50D). */
    val groups: List<WarrantyGroup> = emptyList(),
    /** Extras do mês: lucro estimado (preço à vista de cada uma), fora do lucro da loja. */
    val extrasEstimate: Long = 0,
    /** Vitor: total pago a ele pelas baterias do mês. */
    val vitorPaid: Long = 0,
    val loading: Boolean = true,
) {
    val total: Int get() = list.size
}

/** Baterias do mesmo modelo lançadas no mesmo dia. */
data class WarrantyGroup(val model: String, val createdAt: Long, val tab: WarrantyTab, val items: List<WarrantyClaim>) {
    val count: Int get() = items.size
    val soldCount: Int get() = items.count { it.saleId != null }
    /** Vitor: quanto foi pago a ele por este grupo. */
    val paid: Long get() = items.sumOf { it.replacementCost }
    val key: String get() = "${tab.name}-${items.first().id}"
}

/** Lucro estimado das extras: o preço à vista de cada uma (custo zero), sem entrar no lucro da loja. */
fun extrasEstimate(extras: List<WarrantyClaim>, products: List<Product>): Long {
    val byId = products.associateBy { it.id }
    return extras.filter { it.isExtra }.sumOf { w -> w.returnedProductId?.let { byId[it]?.pricePix } ?: 0L }
}

class WarrantiesViewModel(private val repo: StoreRepository) : MessageViewModel() {
    private val tab = MutableStateFlow(WarrantyTab.EXCHANGES)
    private val offset = MutableStateFlow(0)

    val products: StateFlow<List<Product>> = repo.observeProducts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val state: StateFlow<WarrantiesState> =
        combine(repo.observeWarranties(), tab, offset, currentDateFlow(), repo.observeProducts()) { all, t, off, today, products ->
            val range = Periods.range(PeriodType.MONTH, today, off)
            val ofTab = all.filter { it.status == t.status }
            val inMonth = ofTab.filter { it.createdAt in range }
            WarrantiesState(
                tab = t,
                monthOffset = off,
                monthLabel = Periods.label(PeriodType.MONTH, today, off),
                byModel = WarrantyPeriodSummary.byModel(inMonth),
                list = inMonth,
                groups = inMonth.groupBy { it.returnedModel to Periods.formatDate(it.createdAt) }
                    .map { (key, items) -> WarrantyGroup(key.first, items.maxOf { it.createdAt }, t, items) }
                    .sortedByDescending { it.createdAt },
                extrasEstimate = if (t == WarrantyTab.EXTRAS) extrasEstimate(inMonth, products) else 0,
                vitorPaid = if (t == WarrantyTab.VITOR) inMonth.sumOf { it.replacementCost } else 0,
                loading = false,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WarrantiesState())

    init {
        viewModelScope.launch { runCatching { repo.repairExtras() } }
    }

    fun setTab(t: WarrantyTab) { tab.value = t }
    fun previousMonth() = offset.update { it - 1 }
    fun nextMonth() = offset.update { if (it < 0) it + 1 else it }

    fun register(product: Product, quantity: Int, vitorCost: Long = VITOR_DEFAULT_COST) {
        val t = tab.value
        viewModelScope.launch {
            try {
                when (t) {
                    WarrantyTab.EXTRAS -> repo.registerExtra(product.id, quantity)
                    WarrantyTab.VITOR -> repo.registerVitor(product.id, quantity, vitorCost)
                    WarrantyTab.EXCHANGES -> repo.registerExchange(product.id, quantity)
                }
                offset.value = 0
                message(
                    when (t) {
                        WarrantyTab.EXTRAS -> "$quantity× ${product.model} extra registrada (fora do estoque e do lucro da loja)"
                        WarrantyTab.VITOR -> "$quantity× ${product.model} do Vitor: entrou no estoque com custo de ${Money.format(vitorCost)} cada"
                        WarrantyTab.EXCHANGES -> "$quantity× ${product.model} trocada(s) em garantia"
                    }
                )
            } catch (e: Exception) {
                message(errorMessage(e))
            }
        }
    }

    fun delete(g: WarrantyGroup) {
        viewModelScope.launch {
            try {
                repo.deleteWarranties(g.items.map { it.id })
                message(
                    when (g.tab) {
                        WarrantyTab.EXTRAS -> "Extra excluída e retirada do estoque"
                        WarrantyTab.VITOR -> "Bateria do Vitor excluída e retirada do estoque"
                        WarrantyTab.EXCHANGES -> "Troca excluída"
                    }
                )
            } catch (e: Exception) {
                message(errorMessage(e))
            }
        }
    }
}
