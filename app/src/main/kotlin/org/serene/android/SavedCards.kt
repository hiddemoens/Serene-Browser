package org.serene.android

import android.content.Context
import mozilla.appservices.autofill.Store
import mozilla.appservices.autofill.UpdatableCreditCardFields
import mozilla.appservices.db_crypto.createManagedEncdec
import mozilla.appservices.db_crypto.createStaticKeyManager
import org.mozilla.geckoview.Autocomplete

/** Local only. The store is never registered with SyncManager. */
internal class SavedCards(context: Context, key: String) {
    private val store = Store(context.getDatabasePath("zen-cards.sqlite").absolutePath,
        createManagedEncdec(createStaticKeyManager(key)))

    fun candidates() = store.listCreditCardCandidates().map {
        Autocomplete.CreditCard.Builder().guid(it.guid).name(it.ccName)
            .number("************" + it.ccNumberLast4).expirationMonth(it.ccExpMonth.toString())
            .expirationYear(it.ccExpYear.toString()).build()
    }.toTypedArray()

    fun get(id: String) = store.getCreditCard(id).let {
        Autocomplete.CreditCard.Builder().guid(it.guid).name(it.ccName).number(it.ccNumber)
            .expirationMonth(it.ccExpMonth.toString()).expirationYear(it.ccExpYear.toString()).build()
    }

    fun save(card: Autocomplete.CreditCard) {
        val number = card.number.orEmpty().filterNot { it == ' ' || it == '-' }
        val month = card.expirationMonth.toLongOrNull() ?: error("Missing expiration month")
        val year = card.expirationYear.toLongOrNull() ?: error("Missing expiration year")
        require(number.matches(Regex("[0-9]{12,19}")) && month in 1..12 && year in 2000..9999)
        val fields = UpdatableCreditCardFields(card.name.orEmpty(), number, null, month, year, "")
        val existing = store.getAllCreditCards().firstOrNull { it.ccNumber == number }
        if (existing == null) store.addCreditCard(fields)
        else store.updateCreditCard(existing.guid, fields)
    }

    fun remove(id: String) = store.deleteCreditCard(id)
}
