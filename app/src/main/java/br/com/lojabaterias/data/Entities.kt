package br.com.lojabaterias.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import br.com.lojabaterias.data.sync.IdGenerator
import br.com.lojabaterias.domain.PaymentMethod
import br.com.lojabaterias.domain.PriceTable

/** Valores monetários sempre em centavos. */
@Entity(
    tableName = "products",
    indices = [Index(value = ["model"], unique = true)],
)
data class Product(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    val model: String,
    @ColumnInfo(name = "cost") val cost: Long,
    @ColumnInfo(name = "price_pix") val pricePix: Long,
    @ColumnInfo(name = "price_debit") val priceDebit: Long,
    @ColumnInfo(name = "price_credit") val priceCredit: Long,
    val stock: Int,
    @ColumnInfo(name = "min_stock") val minStock: Int = DEFAULT_MIN_STOCK,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis(),
    /** Amperagem (Ah). 0 = não informada. */
    @ColumnInfo(name = "amperage", defaultValue = "0") val amperage: Int = 0,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
) {
    val prices: PriceTable get() = PriceTable(pricePix, priceDebit, priceCredit)
    val isOutOfStock: Boolean get() = stock <= 0
    val isLowStock: Boolean get() = stock in 1..minStock

    companion object {
        const val DEFAULT_MIN_STOCK = 2
    }
}

object SaleStatus {
    const val ACTIVE = "ACTIVE"
    const val CANCELED = "CANCELED"
}

@Entity(
    tableName = "sales",
    indices = [Index("date_time"), Index("status")],
)
data class Sale(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    @ColumnInfo(name = "date_time") val dateTime: Long,
    @ColumnInfo(name = "payment_method") val paymentMethod: String,
    @ColumnInfo(name = "gross_amount") val grossAmount: Long,
    val discount: Long,
    @ColumnInfo(name = "final_amount") val finalAmount: Long,
    @ColumnInfo(name = "total_cost") val totalCost: Long,
    @ColumnInfo(name = "gross_profit") val grossProfit: Long,
    val status: String = SaleStatus.ACTIVE,
    @ColumnInfo(name = "canceled_at") val canceledAt: Long? = null,
    /** Sucatas deixadas pelo cliente nesta venda. */
    @ColumnInfo(name = "scrap_returned", defaultValue = "0") val scrapReturned: Int = 0,
    /** Amperagem das sucatas deixadas. */
    @ColumnInfo(name = "scrap_amperage") val scrapAmperage: Int? = null,
    /** Sucatas que o cliente não deixou. */
    @ColumnInfo(name = "scrap_missing", defaultValue = "0") val scrapMissing: Int = 0,
    /** Valor cobrado pelas sucatas faltantes (já incluído no valor final). */
    @ColumnInfo(name = "scrap_charge", defaultValue = "0") val scrapCharge: Long = 0,
    /** Taxa da maquininha (crédito/débito), já descontada do lucro bruto. */
    @ColumnInfo(name = "card_fee", defaultValue = "0") val cardFee: Long = 0,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
) {
    val payment: PaymentMethod get() = PaymentMethod.fromName(paymentMethod)
    val isCanceled: Boolean get() = status == SaleStatus.CANCELED

    /** false para vendas registradas antes do controle de sucatas. */
    val hasScrapInfo: Boolean get() = scrapReturned > 0 || scrapMissing > 0
}

@Entity(
    tableName = "sale_items",
    foreignKeys = [
        ForeignKey(
            entity = Sale::class,
            parentColumns = ["id"],
            childColumns = ["sale_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("sale_id"), Index("product_id")],
)
data class SaleItem(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    @ColumnInfo(name = "sale_id") val saleId: Long,
    /** Sem FK para permitir manter o histórico mesmo que o produto seja excluído. */
    @ColumnInfo(name = "product_id") val productId: Long,
    /** Modelo no momento da venda. */
    @ColumnInfo(name = "model_snapshot") val modelSnapshot: String,
    val quantity: Int,
    @ColumnInfo(name = "unit_price") val unitPrice: Long,
    /** Custo unitário no momento da venda (custo histórico). */
    @ColumnInfo(name = "unit_cost") val unitCost: Long,
    val subtotal: Long,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
)

data class SaleWithItems(
    @Embedded val sale: Sale,
    @Relation(parentColumn = "id", entityColumn = "sale_id")
    val items: List<SaleItem>,
    /** Pagamento dividido (vazio = pagou tudo em [Sale.payment]). */
    @Relation(parentColumn = "id", entityColumn = "sale_id")
    val payments: List<SalePayment> = emptyList(),
) {
    val modelsLabel: String get() = items.joinToString(", ") { it.modelSnapshot }
    val quantity: Int get() = items.sumOf { it.quantity }
    val isSplit: Boolean get() = payments.size > 1

    /** Quanto entrou em cada forma de pagamento. */
    val paymentParts: List<Pair<PaymentMethod, Long>>
        get() = if (isSplit) payments.map { PaymentMethod.fromName(it.method) to it.amount }.sortedByDescending { it.second }
        else listOf(sale.payment to sale.finalAmount)

    /** "PIX" ou, dividido, "Dinheiro + Crédito". */
    val paymentLabel: String get() = paymentParts.joinToString(" + ") { it.first.label }
}

/** Uma parte de um pagamento dividido (ex.: R$ 100 no dinheiro). */
@Entity(tableName = "sale_payments", indices = [Index("sale_id")])
data class SalePayment(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    @ColumnInfo(name = "sale_id") val saleId: Long,
    val method: String,
    val amount: Long,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
)

object MovementType {
    const val INITIAL = "INITIAL"
    const val ENTRY = "ENTRY"
    const val ADJUSTMENT = "ADJUSTMENT"
    const val SALE = "SALE"
    const val SALE_EDIT = "SALE_EDIT"
    const val SALE_CANCEL = "SALE_CANCEL"
    const val LOAN_OUT = "LOAN_OUT"
    const val LOAN_RETURN = "LOAN_RETURN"
    const val WARRANTY_OUT = "WARRANTY_OUT"
    const val WARRANTY_IN = "WARRANTY_IN"
    const val EXTRA_IN = "EXTRA_IN"
    const val VITOR_IN = "VITOR_IN"

    fun label(type: String): String = when (type) {
        LOAN_OUT -> "Emprestada (carga)"
        LOAN_RETURN -> "Devolvida (carga)"
        WARRANTY_OUT -> "Troca em garantia"
        WARRANTY_IN -> "Reposição da fábrica"
        EXTRA_IN -> "Extra (ganhada)"
        VITOR_IN -> "Bateria do Vitor"
        INITIAL -> "Estoque inicial"
        ENTRY -> "Entrada"
        ADJUSTMENT -> "Ajuste"
        SALE -> "Venda"
        SALE_EDIT -> "Edição de venda"
        SALE_CANCEL -> "Cancelamento de venda"
        else -> type
    }

    /** Tipos que podem ser excluídos individualmente (os ligados a vendas são excluídos com a venda). */
    fun isDeletable(type: String): Boolean = type in setOf(INITIAL, ENTRY, ADJUSTMENT)
}

@Entity(
    tableName = "stock_movements",
    indices = [Index("product_id"), Index("date_time")],
)
data class StockMovement(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    @ColumnInfo(name = "product_id") val productId: Long,
    @ColumnInfo(name = "date_time") val dateTime: Long,
    val type: String,
    /** Variação do estoque (+ entrada, − saída). */
    val quantity: Int,
    @ColumnInfo(name = "stock_after") val stockAfter: Int,
    @ColumnInfo(name = "sale_id") val saleId: Long? = null,
    val note: String? = null,
    /** Custo unitário informado na entrada (opcional). */
    @ColumnInfo(name = "unit_cost") val unitCost: Long? = null,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
)

/** Valor de referência da sucata por amperagem. */
@Entity(
    tableName = "scrap_prices",
    indices = [Index(value = ["amperage"], unique = true)],
)
data class ScrapPrice(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    val amperage: Int,
    /** Valor da sucata em centavos. */
    val value: Long,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
)

object ScrapMovementType {
    const val SALE_IN = "SALE_IN"
    const val MANUAL_IN = "MANUAL_IN"
    const val PURCHASE = "PURCHASE"
    const val SOLD = "SOLD"
    const val ADJUSTMENT = "ADJUSTMENT"
    const val SALE_EDIT = "SALE_EDIT"
    const val SALE_CANCEL = "SALE_CANCEL"
    /** Vale de casco pago: o cliente trouxe o casco e recebeu de volta o valor cobrado na venda. */
    const val VOUCHER_PAID = "VOUCHER_PAID"
    /** Marca que o cliente levou vale na venda (quantidade 0: não mexe no estoque de sucatas). */
    const val VOUCHER_ISSUED = "VOUCHER_ISSUED"

    fun label(type: String): String = when (type) {
        SALE_IN -> "Recebida na venda"
        VOUCHER_PAID -> "Vale pago (casco devolvido)"
        VOUCHER_ISSUED -> "Vale entregue ao cliente"
        MANUAL_IN -> "Entrada manual"
        PURCHASE -> "Compra de sucatas"
        SOLD -> "Venda de sucatas"
        ADJUSTMENT -> "Ajuste"
        SALE_EDIT -> "Edição de venda"
        SALE_CANCEL -> "Cancelamento de venda"
        else -> type
    }

    /** Tipos que podem ser excluídos individualmente (os ligados a vendas são excluídos com a venda). */
    fun isDeletable(type: String): Boolean = type in setOf(MANUAL_IN, PURCHASE, SOLD, ADJUSTMENT, VOUCHER_PAID)
}

/** Movimentação do estoque de sucatas. O estoque é a soma das quantidades por amperagem. */
@Entity(
    tableName = "scrap_movements",
    indices = [Index("date_time"), Index("amperage"), Index("sale_id")],
)
data class ScrapMovement(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    @ColumnInfo(name = "date_time") val dateTime: Long,
    val type: String,
    val amperage: Int,
    /** Variação (+ entrada, − saída). */
    val quantity: Int,
    /** Valor recebido (venda de sucatas) ou pago (compra de sucatas / vale devolvido), em centavos. */
    val amount: Long = 0,
    @ColumnInfo(name = "sale_id") val saleId: Long? = null,
    val note: String? = null,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
)

/** Estoque de sucatas de uma amperagem. */
data class ScrapStock(
    val amperage: Int,
    val quantity: Int,
)

/** Sucatas vendidas (ao reciclador) em um período. */
data class ScrapSoldSummary(
    val quantity: Int = 0,
    val amount: Long = 0,
)

object ChargeStatus {
    const val IN_SHOP = "IN_SHOP"
    const val READY = "READY"
    const val DELIVERED = "DELIVERED"

    fun label(status: String): String = when (status) {
        IN_SHOP -> "Na carga"
        READY -> "Pronta"
        DELIVERED -> "Entregue"
        else -> status
    }
}

/** Bateria de cliente recebida para carga. */
@Entity(tableName = "charge_services", indices = [Index("received_at"), Index("status")])
data class ChargeService(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    @ColumnInfo(name = "customer_name") val customerName: String,
    val phone: String = "",
    /** Descrição da bateria do cliente (modelo, marca...). */
    @ColumnInfo(name = "battery_description") val batteryDescription: String = "",
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    /** Valor cobrado pela carga, em centavos. */
    val price: Long,
    val paid: Boolean = false,
    @ColumnInfo(name = "paid_at") val paidAt: Long? = null,
    @ColumnInfo(name = "payment_method") val paymentMethod: String? = null,
    /** Bateria da loja emprestada ao cliente enquanto a dele carrega. */
    @ColumnInfo(name = "loan_product_id") val loanProductId: Long? = null,
    @ColumnInfo(name = "loan_model") val loanModel: String? = null,
    @ColumnInfo(name = "loan_movement_id") val loanMovementId: Long? = null,
    @ColumnInfo(name = "loan_return_movement_id") val loanReturnMovementId: Long? = null,
    val status: String = ChargeStatus.IN_SHOP,
    @ColumnInfo(name = "delivered_at") val deliveredAt: Long? = null,
    val note: String? = null,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
) {
    /** Emprestou uma bateria da loja (usada, fora do estoque; detalhes na observação). */
    val hasLoan: Boolean get() = loanModel != null || loanProductId != null

    companion object {
        /** Marca gravada quando a loja empresta uma bateria usada (sem controle de estoque). */
        const val LOAN_USED = "Bateria usada da loja"
    }
    val isOpen: Boolean get() = status != ChargeStatus.DELIVERED
}

/** Tipo de cada registro da tela de Garantias (cada registro = 1 bateria). */
object WarrantyStatus {
    /** Bateria trocada em garantia (não mexe no estoque). */
    const val EXCHANGE = "EXCHANGE"
    /** Bateria extra ganhada: entra no estoque com custo zero. */
    const val EXTRA = "EXTRA"
    /** Bateria Heliar do Vitor: entra no estoque com o custo pago a ele (padrão R$ 150, em [WarrantyClaim.replacementCost]). */
    const val VITOR = "VITOR"
}

/** Valor padrão pago ao Vitor por bateria (centavos). */
const val VITOR_DEFAULT_COST = 15_000L

/**
 * Registro da tela de Garantias: uma bateria trocada ([WarrantyStatus.EXCHANGE]) ou uma extra ganhada
 * ([WarrantyStatus.EXTRA]). Usa só modelo, data e, na extra, a entrada no estoque ([inMovementId]) e a
 * venda que a consumiu com custo zero ([saleId]). As demais colunas são de uma versão antiga e ficam vazias.
 */
@Entity(tableName = "warranty_claims", indices = [Index("sale_id"), Index("status"), Index("created_at")])
data class WarrantyClaim(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    /** Extra: venda em que esta bateria saiu com custo zero (null = ainda no estoque). */
    @ColumnInfo(name = "sale_id") val saleId: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "customer_name") val customerName: String = "",
    /** Bateria que o cliente trouxe. */
    @ColumnInfo(name = "returned_product_id") val returnedProductId: Long? = null,
    @ColumnInfo(name = "returned_model") val returnedModel: String,
    /** Resultado do teste. */
    val defective: Boolean,
    /** Bateria nova entregue ao cliente. */
    @ColumnInfo(name = "replacement_product_id") val replacementProductId: Long? = null,
    @ColumnInfo(name = "replacement_model") val replacementModel: String? = null,
    @ColumnInfo(name = "replacement_cost") val replacementCost: Long = 0,
    @ColumnInfo(name = "out_movement_id") val outMovementId: Long? = null,
    /** Diferença paga pelo cliente (bateria melhor/diferente). */
    @ColumnInfo(name = "difference_amount") val differenceAmount: Long = 0,
    @ColumnInfo(name = "difference_method") val differenceMethod: String? = null,
    val status: String,
    @ColumnInfo(name = "collected_at") val collectedAt: Long? = null,
    @ColumnInfo(name = "resolved_at") val resolvedAt: Long? = null,
    /** Bateria enviada pela fábrica e aceita. */
    @ColumnInfo(name = "factory_product_id") val factoryProductId: Long? = null,
    @ColumnInfo(name = "factory_model") val factoryModel: String? = null,
    @ColumnInfo(name = "in_movement_id") val inMovementId: Long? = null,
    /** Registro das reposições recusadas (modelo diferente etc.). */
    @ColumnInfo(name = "refusal_notes") val refusalNotes: String? = null,
    /** Destino da bateria usada quando a garantia é negada. */
    @ColumnInfo(name = "used_destination") val usedDestination: String? = null,
    @ColumnInfo(name = "used_destination_at") val usedDestinationAt: Long? = null,
    @ColumnInfo(name = "used_sale_value") val usedSaleValue: Long = 0,
    @ColumnInfo(name = "scrap_movement_id") val scrapMovementId: Long? = null,
    val note: String? = null,
    /** Número de série (de fábrica) da bateria que o cliente trouxe. */
    @ColumnInfo(name = "returned_serial") val returnedSerial: String? = null,
    /** Data da venda original, conforme o papel da garantia. */
    @ColumnInfo(name = "returned_sale_date") val returnedSaleDate: Long? = null,
    /** Número de série (de fábrica) da bateria nova entregue. */
    @ColumnInfo(name = "replacement_serial") val replacementSerial: String? = null,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
) {
    val isExtra: Boolean get() = status == WarrantyStatus.EXTRA
    /** Extra antiga que ainda conta no estoque (registrada quando as extras entravam nele). */
    val isExtraInStock: Boolean get() = isExtra && saleId == null && inMovementId != null
    val isVitor: Boolean get() = status == WarrantyStatus.VITOR
    val isExchange: Boolean get() = status == WarrantyStatus.EXCHANGE
}

/** Registro de exclusão local, ainda não enviado para a nuvem. */
@Entity(tableName = "tombstones")
data class Tombstone(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "table_name") val tableName: String,
    @ColumnInfo(name = "record_id") val recordId: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long = System.currentTimeMillis(),
)

/** Totais agregados para o dashboard. */
data class PeriodSummary(
    /** Quantidade de vendas (atendimentos). */
    val count: Int = 0,
    /** Quantidade de baterias vendidas (soma das quantidades dos itens). */
    val units: Int = 0,
    val revenue: Long = 0,
    val profit: Long = 0,
)

/** Tipos de registro da tela de Despesas. */
object ExpenseKind {
    /** Conta fixa (modelo que aparece todo mês como "a pagar"). */
    const val BILL = "BILL"
    /** Despesa paga (avulsa ou pagamento de uma conta fixa). */
    const val PAYMENT = "PAYMENT"
    /** Retirada de sócio (divisão do lucro, não é despesa). O nome do sócio fica em [Expense.category]. */
    const val WITHDRAWAL = "WITHDRAWAL"
    /** Saldo inicial do caixa (gaveta + banco) na data [Expense.date]. Só existe um. */
    const val OPENING = "OPENING"
}

/** Categorias das despesas, na ordem em que aparecem. */
object ExpenseCategory {
    /** Boletos de fornecedor agora ficam em "Notas fiscais" (o custo das baterias já sai do lucro nas vendas). */
    val ALL = listOf(
        "Aluguel", "Água", "Luz", "Internet/Telefone", "Funcionários", "Impostos/Taxas",
        "Manutenção", "Transporte/Combustível", "Material/Limpeza", "Outros",
    )
}

/**
 * Despesa da loja. [ExpenseKind.BILL] = conta fixa mensal (vence no dia [dueDay]);
 * [ExpenseKind.PAYMENT] = dinheiro que saiu na data [date] (avulsa, ou a conta [billId] do mês [billMonth]).
 */
@Entity(tableName = "expenses", indices = [Index("date"), Index("kind"), Index("bill_id")])
data class Expense(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    val kind: String,
    val category: String,
    val description: String,
    /** Valor em centavos. */
    val amount: Long,
    val date: Long,
    @ColumnInfo(name = "due_day") val dueDay: Int? = null,
    @ColumnInfo(name = "bill_id") val billId: Long? = null,
    /** Mês pago da conta fixa, no formato AAAAMM (ex.: 202609). */
    @ColumnInfo(name = "bill_month") val billMonth: Int? = null,
    /** Conta fixa ativa (as desativadas deixam de aparecer nos próximos meses). */
    val active: Boolean = true,
    val note: String? = null,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
) {
    val isBill: Boolean get() = kind == ExpenseKind.BILL
}

object InvoiceStatus {
    /** Nota lançada, baterias ainda não chegaram. */
    const val WAITING = "WAITING"
    /** Baterias chegaram (as que chegaram entram no estoque, se marcado na chegada). */
    const val RECEIVED = "RECEIVED"
}

/** Bateria de uma nota fiscal (ex.: 10× BE50D a R$ 300,00). */
data class InvoiceItem(
    val model: String,
    val quantity: Int,
    val unitCost: Long,
    val productId: Long? = null,
    /** Quantas chegaram (null = nota ainda não recebida, ou recebida antes do controle de estoque). */
    val received: Int? = null,
    /** Entrada no estoque criada na chegada (null = não entrou no estoque). */
    val movementId: Long? = null,
    /** Subtotal da linha na nota, sem desconto (null = linha antiga: valor unitário × quantidade). */
    val grossTotal: Long? = null,
    /** Desconto da linha inteira (não é por bateria). */
    val discountTotal: Long = 0,
    /** Bonificação (nota sem boletos): a nota de compra cujo custo ela baixa. */
    val bonusFor: Long? = null,
    /**
     * Linha que veio de bonificação dentro de uma nota de compra (ex.: 10 compradas + 1 de bonificação).
     * Não é paga: o valor pago pelas outras linhas é dividido também por estas baterias. [grossTotal] guarda
     * o valor de referência da linha (o que ela valeria), usado só para a divisão.
     */
    val bonus: Boolean = false,
) {
    /** Subtotal com desconto: exatamente o valor pago na nota (zero nas linhas de bonificação). */
    val subtotal: Long get() = if (bonus) 0 else grossTotal?.let { it - discountTotal } ?: (unitCost * quantity)

    companion object {
        /** Linha da nota: (subtotal − desconto) ÷ quantidade = custo de cada bateria (arredondado). */
        fun fromTotals(
            model: String,
            quantity: Int,
            grossTotal: Long,
            discountTotal: Long,
            productId: Long? = null,
            bonus: Boolean = false,
        ): InvoiceItem {
            val net = if (bonus) 0 else (grossTotal - discountTotal).coerceAtLeast(0)
            return InvoiceItem(
                model = model,
                quantity = quantity,
                unitCost = if (quantity > 0) (net + quantity / 2) / quantity else 0,
                productId = productId,
                grossTotal = grossTotal,
                discountTotal = if (bonus) 0 else discountTotal.coerceAtMost(grossTotal),
                bonus = bonus,
            )
        }
    }
}

/**
 * Nota fiscal de compra (fornecedor/fábrica). As baterias ficam em [itemsJson] (lista de [InvoiceItem]);
 * os boletos, na tabela [InvoiceBill]. Ao marcar a chegada, as baterias recebidas entram no estoque.
 */
@Entity(tableName = "invoices", indices = [Index("issue_date")])
data class Invoice(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    val number: String,
    val supplier: String,
    @ColumnInfo(name = "issue_date") val issueDate: Long,
    @ColumnInfo(name = "items") val itemsJson: String,
    /** Valor total da nota, em centavos. */
    val total: Long,
    val status: String = InvoiceStatus.WAITING,
    @ColumnInfo(name = "received_at") val receivedAt: Long? = null,
    /** Observação da chegada (ex.: "faltou 1 BE50D"). */
    @ColumnInfo(name = "received_note") val receivedNote: String? = null,
    val note: String? = null,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
) {
    val isReceived: Boolean get() = status == InvoiceStatus.RECEIVED
}

/** Boleto (parcela) de uma nota fiscal. */
@Entity(tableName = "invoice_bills", indices = [Index("invoice_id"), Index("due_date")])
data class InvoiceBill(
    @PrimaryKey(autoGenerate = true) val id: Long = IdGenerator.next(),
    @ColumnInfo(name = "invoice_id") val invoiceId: Long,
    @ColumnInfo(name = "due_date") val dueDate: Long,
    val amount: Long,
    /** Quando foi pago (null = a pagar). */
    @ColumnInfo(name = "paid_at") val paidAt: Long? = null,
    /** Controle de sincronização: momento da última alteração local. */
    @ColumnInfo(name = "updated_at", defaultValue = "0") val updatedAt: Long = System.currentTimeMillis(),
    /** Controle de sincronização: alteração ainda não enviada para a nuvem. */
    @ColumnInfo(name = "dirty", defaultValue = "1") val dirty: Boolean = true,
) {
    val isPaid: Boolean get() = paidAt != null
}

data class InvoiceWithBills(
    @Embedded val invoice: Invoice,
    @Relation(parentColumn = "id", entityColumn = "invoice_id")
    val bills: List<InvoiceBill>,
) {
    val sortedBills: List<InvoiceBill> get() = bills.sortedBy { it.dueDate }
    val paidCount: Int get() = bills.count { it.isPaid }
    val openAmount: Long get() = bills.filter { !it.isPaid }.sumOf { it.amount }
    val isFullyPaid: Boolean get() = bills.isNotEmpty() && bills.all { it.isPaid }
    /** Nota sem boletos = bonificação do fornecedor: nada a pagar; baixa o custo da nota de compra ligada a ela. */
    val isBonus: Boolean get() = bills.isEmpty()
}
