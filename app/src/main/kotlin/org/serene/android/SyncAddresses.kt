package org.serene.android

import android.content.Context
import mozilla.appservices.autofill.Store
import mozilla.appservices.autofill.UpdatableAddressFields
import mozilla.appservices.db_crypto.createManagedEncdec
import mozilla.appservices.db_crypto.createStaticKeyManager
import org.mozilla.geckoview.Autocomplete

/** Only the addresses engine is selected. Payment data is never requested or filled. */
internal class SyncAddresses(context: Context, key: String) : AutoCloseable {
    private val store = Store(context.getDatabasePath(DB).absolutePath,
        createManagedEncdec(createStaticKeyManager(key)))

    init {
        store.registerWithSyncManager()
    }

    fun count() = store.countAllAddresses()

    fun all() = store.getAllAddresses().map {
        Autocomplete.Address.Builder().guid(it.guid).name(it.name).organization(it.organization)
            .streetAddress(it.streetAddress).addressLevel1(it.addressLevel1)
            .addressLevel2(it.addressLevel2).addressLevel3(it.addressLevel3)
            .postalCode(it.postalCode).country(it.country).tel(it.tel).email(it.email).build()
    }.toTypedArray()

    fun save(address: Autocomplete.Address) {
        val fields = fields(address)
        require(fields.name.isNotBlank() && fields.streetAddress.isNotBlank() && fields.postalCode.isNotBlank())
        val guid = address.guid
        if (!guid.isNullOrEmpty()) store.updateAddress(guid, fields)
        else if (all().none { fields(it) == fields }) store.addAddress(fields)
    }

    override fun close() {
        try { store.shutdown() } finally { store.close() }
    }

    companion object {
        const val DB = "mozilla-addresses.sqlite"
        fun fields(a: Autocomplete.Address) = UpdatableAddressFields(
            a.name.orEmpty().ifBlank {
                listOfNotNull(a.givenName, a.additionalName, a.familyName).filter { it.isNotBlank() }.joinToString(" ")
            }, a.organization.orEmpty(), a.streetAddress.orEmpty(), a.addressLevel3.orEmpty(),
            a.addressLevel2.orEmpty(), a.addressLevel1.orEmpty(), a.postalCode.orEmpty(),
            a.country.orEmpty(), a.tel.orEmpty(), a.email.orEmpty())
    }
}
