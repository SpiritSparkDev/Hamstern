package app.hamstern.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.hamstern.R
import app.hamstern.data.AppData
import app.hamstern.data.Repository
import app.hamstern.domain.Debt
import app.hamstern.domain.formatCents
import app.hamstern.ui.Ui
import app.hamstern.ui.components.EmptyState
import app.hamstern.ui.components.HamsternTopBar
import app.hamstern.ui.components.Ic
import app.hamstern.ui.components.Panel
import app.hamstern.ui.components.SectionTitle
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val DAY = DateTimeFormatter.ofPattern("d.M.yyyy")

private class Entry(val id: String, val at: Instant, val title: String, val cents: Int, val delete: suspend Repository.(Boolean) -> Unit)

/** Wer schuldet wem wie viel, mit allen Einkäufen und Zahlungen dahinter. */
@Composable
fun SettlementScreen(ui: Ui, data: AppData) {
    val debts = remember(data) { data.debts() }
    val entries = remember(data) {
        val receipts = data.more.receipts.map { r ->
            val shop = data.store(r.storeId)?.name ?: data.chain(r.chainId)?.name ?: "Einkauf"
            Entry(r.id, r.purchasedAt, "$shop, bezahlt von ${data.nameOf(r.personId)}", r.totalCents ?: data.prices.all.filter { it.receiptId == r.id }.sumOf { it.amountCents }) { setReceiptDeleted(r.id, it) }
        }
        val payments = data.more.payments.map { p ->
            Entry(p.id, p.paidAt, "Zahlung von ${data.nameOf(p.fromPersonId)} an ${data.nameOf(p.toPersonId)}", p.amountCents) { setPaymentDeleted(p.id, it) }
        }
        (receipts + payments).sortedByDescending { it.at }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        HamsternTopBar("Abrechnung", ui::back)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                data.persons.size < 2 -> item { EmptyState(R.drawable.ic_users, "Noch allein im Haushalt", "Lege in den Einstellungen eine zweite Person an. Dann rechnet Hamstern aus, wer wem etwas schuldet.") }
                debts.isEmpty() -> item { EmptyState(R.drawable.ic_circle_check, "Alles ausgeglichen", if (entries.isEmpty()) "Trag nach dem Einkauf die Preise ein oder lies den Kassenzettel ein, dann steht hier, wer wem etwas schuldet." else "Niemand schuldet jemandem etwas.") }
            }
            items(debts, key = { it.from + it.to }) { debt -> DebtRow(ui, data, debt) }
            item {
                Text(
                    "Artikel „auf Wunsch von“ zahlen die, für die sie sind. Alles andere, auch Pfand, teilt ihr gleich auf. Private Listen zählen nicht mit.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (entries.isNotEmpty()) {
                item { SectionTitle("Einkäufe und Zahlungen", Modifier.padding(top = 10.dp)) }
                items(entries, key = { it.id }) { entry ->
                    Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(entry.title, style = MaterialTheme.typography.bodyLarge)
                            Text(DAY.format(entry.at.atZone(ZoneId.systemDefault())), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(formatCents(entry.cents), style = MaterialTheme.typography.titleMedium)
                        IconButton({
                            ui.run { entry.delete(this, true) }
                            ui.message("Eintrag gelöscht", "Rückgängig") { entry.delete(this, false) }
                        }) { Ic(R.drawable.ic_trash, "${entry.title} löschen", Modifier.size(20.dp)) }
                    }
                }
            }
        }
    }
}

private fun AppData.nameOf(id: String?) = if (id == meId) "dir" else person(id)?.name ?: "unbekannt"

@Composable
private fun DebtRow(ui: Ui, data: AppData, debt: Debt) {
    val from = data.person(debt.from)?.name.orEmpty()
    val to = data.person(debt.to)?.name.orEmpty()
    Panel {
        Row(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (data.meId) {
                        debt.from -> "Du schuldest $to"
                        debt.to -> "$from schuldet dir"
                        else -> "$from schuldet $to"
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(formatCents(debt.cents), style = MaterialTheme.typography.headlineSmall)
            }
            Button({
                ui.run {
                    val id = pay(debt)
                    ui.message("${formatCents(debt.cents)} beglichen", "Rückgängig") { setPaymentDeleted(id, true) }
                }
            }, shape = MaterialTheme.shapes.small) { Text("Beglichen") }
        }
    }
}
