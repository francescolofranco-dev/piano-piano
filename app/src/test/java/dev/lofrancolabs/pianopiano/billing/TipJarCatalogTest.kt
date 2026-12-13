package dev.lofrancolabs.pianopiano.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TipJarCatalogTest {

    @Test
    fun buildTierOffersOrdersTiersCanonicallyAndFiltersInvalidEntries() {
        val fetched = listOf(
            TipProductOffer(productId = "unknown_sku", formattedPrice = "€99.00", offerToken = "tok-x"),
            TipProductOffer(productId = TipTier.GRAND_BLEND.productId, formattedPrice = "€9.99", offerToken = "tok-large"),
            TipProductOffer(productId = TipTier.ESPRESSO.productId, formattedPrice = "   ", offerToken = "tok-blank"),
            TipProductOffer(productId = TipTier.ESPRESSO.productId, formattedPrice = "€1.99", offerToken = "tok-small"),
            TipProductOffer(productId = TipTier.ESPRESSO.productId, formattedPrice = "€2.99", offerToken = "tok-dup")
        )

        val items = TipJarCatalog.buildTierOffers(fetched)

        assertEquals(listOf(TipTier.ESPRESSO, TipTier.CAPPUCCINO, TipTier.GRAND_BLEND), items.map { it.tier })

        assertTrue(items[0].isAvailable)
        assertEquals("€1.99", items[0].formattedPrice)
        assertEquals("tok-small", items[0].offerToken)

        assertFalse(items[1].isAvailable)
        assertNull(items[1].formattedPrice)
        assertNull(items[1].offerToken)

        assertTrue(items[2].isAvailable)
        assertEquals("€9.99", items[2].formattedPrice)
        assertEquals("tok-large", items[2].offerToken)
    }

    @Test
    fun reduceProductLoadResultMarksUnavailableWhenPlayReturnsNoActiveTiers() {
        val initial = TipJarUiState(status = TipJarStatus.LOADING)

        val next = TipJarCatalog.reduceProductLoadResult(
            current = initial,
            responseCode = BillingResponseCode.OK,
            fetchedOffers = emptyList()
        )

        assertEquals(TipJarStatus.UNAVAILABLE, next.status)
        assertFalse(next.hasAnyAvailableTier)
        assertTrue(!next.message.isNullOrBlank())
    }

    @Test
    fun reduceProductLoadResultSeparatesBillingUnavailableFromTransientErrors() {
        val initial = TipJarUiState(status = TipJarStatus.LOADING)

        val unavailable = TipJarCatalog.reduceProductLoadResult(
            current = initial,
            responseCode = BillingResponseCode.BILLING_UNAVAILABLE,
            fetchedOffers = emptyList()
        )
        assertEquals(TipJarStatus.UNAVAILABLE, unavailable.status)

        val transientError = TipJarCatalog.reduceProductLoadResult(
            current = initial,
            responseCode = BillingResponseCode.SERVICE_UNAVAILABLE,
            fetchedOffers = emptyList()
        )
        assertEquals(TipJarStatus.ERROR, transientError.status)
    }

    @Test
    fun reduceProductLoadResultPreservesThankYouAndPendingOnRefresh() {
        val offers = listOf(
            TipProductOffer(productId = TipTier.CAPPUCCINO.productId, formattedPrice = "€4.99", offerToken = "tok-med")
        )

        val thankYouState = TipJarUiState(
            status = TipJarStatus.THANK_YOU,
            lastThankedTier = TipTier.CAPPUCCINO
        )
        val refreshedThankYou = TipJarCatalog.reduceProductLoadResult(
            current = thankYouState,
            responseCode = BillingResponseCode.OK,
            fetchedOffers = offers
        )
        assertEquals(TipJarStatus.THANK_YOU, refreshedThankYou.status)
        assertEquals(TipTier.CAPPUCCINO, refreshedThankYou.lastThankedTier)
        assertTrue(refreshedThankYou.hasAnyAvailableTier)

        val pendingState = TipJarUiState(
            status = TipJarStatus.PENDING,
            message = "Pending approval"
        )
        val refreshedPending = TipJarCatalog.reduceProductLoadResult(
            current = pendingState,
            responseCode = BillingResponseCode.OK,
            fetchedOffers = offers
        )
        assertEquals(TipJarStatus.PENDING, refreshedPending.status)
        assertEquals("Pending approval", refreshedPending.message)
    }

    @Test
    fun fromProductIdResolvesKnownTiersAndRejectsUnknown() {
        assertEquals(TipTier.ESPRESSO, TipTier.fromProductId("tip_coffee_small"))
        assertEquals(TipTier.CAPPUCCINO, TipTier.fromProductId("tip_coffee_medium"))
        assertEquals(TipTier.GRAND_BLEND, TipTier.fromProductId("tip_coffee_large"))
        assertNull(TipTier.fromProductId("other"))
        assertNull(TipTier.fromProductId(null))
    }
}
