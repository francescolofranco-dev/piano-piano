package dev.lofrancolabs.pianopiano.billing

import com.android.billingclient.api.BillingClient.BillingResponseCode

enum class TipTier(
    val productId: String,
    val title: String,
    val subtitle: String,
    val cupCount: Int
) {
    ESPRESSO(
        productId = "tip_coffee_small",
        title = "Espresso",
        subtitle = "A quick shot of coffee",
        cupCount = 1
    ),
    CAPPUCCINO(
        productId = "tip_coffee_medium",
        title = "Cappuccino",
        subtitle = "A warm coffee break",
        cupCount = 2
    ),
    GRAND_BLEND(
        productId = "tip_coffee_large",
        title = "Grand Blend",
        subtitle = "Extra studio fuel",
        cupCount = 3
    );

    companion object {
        val allProductIds: Set<String> = entries.mapTo(LinkedHashSet()) { it.productId }

        fun fromProductId(productId: String?): TipTier? =
            entries.firstOrNull { it.productId == productId }
    }
}

data class TipProductOffer(
    val productId: String,
    val formattedPrice: String,
    val offerToken: String? = null
)

data class TipOfferItem(
    val tier: TipTier,
    val formattedPrice: String? = null,
    val offerToken: String? = null
) {
    val isAvailable: Boolean get() = !formattedPrice.isNullOrBlank()
}

enum class TipJarStatus {
    IDLE,
    LOADING,
    READY,
    PURCHASING,
    PENDING,
    THANK_YOU,
    UNAVAILABLE,
    ERROR
}

data class TipJarUiState(
    val status: TipJarStatus = TipJarStatus.IDLE,
    val tiers: List<TipOfferItem> = TipJarCatalog.emptyTiers(),
    val purchasingProductId: String? = null,
    val lastThankedTier: TipTier? = null,
    val message: String? = null
) {
    val hasAnyAvailableTier: Boolean get() = tiers.any { it.isAvailable }
}

object TipJarCatalog {

    fun emptyTiers(): List<TipOfferItem> =
        TipTier.entries.map { TipOfferItem(tier = it) }

    fun buildTierOffers(fetchedOffers: List<TipProductOffer>): List<TipOfferItem> {
        val offerByProductId = HashMap<String, TipProductOffer>(fetchedOffers.size)
        for (offer in fetchedOffers) {
            if (offer.formattedPrice.isBlank()) continue
            if (offer.productId !in TipTier.allProductIds) continue
            offerByProductId.putIfAbsent(offer.productId, offer)
        }
        return TipTier.entries.map { tier ->
            val match = offerByProductId[tier.productId]
            TipOfferItem(
                tier = tier,
                formattedPrice = match?.formattedPrice,
                offerToken = match?.offerToken?.takeIf { it.isNotBlank() }
            )
        }
    }

    fun reduceProductLoadResult(
        current: TipJarUiState,
        responseCode: Int,
        fetchedOffers: List<TipProductOffer>
    ): TipJarUiState {
        if (responseCode != BillingResponseCode.OK) {
            val status = if (responseCode == BillingResponseCode.BILLING_UNAVAILABLE ||
                responseCode == BillingResponseCode.FEATURE_NOT_SUPPORTED
            ) {
                TipJarStatus.UNAVAILABLE
            } else {
                TipJarStatus.ERROR
            }
            return current.copy(
                status = status,
                purchasingProductId = null,
                message = formatBillingErrorMessage(responseCode)
            )
        }

        val orderedTiers = buildTierOffers(fetchedOffers)
        val hasAvailable = orderedTiers.any { it.isAvailable }
        if (!hasAvailable) {
            return current.copy(
                status = TipJarStatus.UNAVAILABLE,
                tiers = orderedTiers,
                purchasingProductId = null,
                message = "Coffee tiers are not available on Google Play yet. Please check back soon."
            )
        }

        val preservedStatus = when (current.status) {
            TipJarStatus.THANK_YOU -> TipJarStatus.THANK_YOU
            TipJarStatus.PENDING -> TipJarStatus.PENDING
            else -> TipJarStatus.READY
        }
        val preservedMessage = when (preservedStatus) {
            TipJarStatus.PENDING -> current.message
            else -> null
        }

        return current.copy(
            status = preservedStatus,
            tiers = orderedTiers,
            purchasingProductId = null,
            message = preservedMessage
        )
    }

    fun formatBillingErrorMessage(responseCode: Int): String = when (responseCode) {
        BillingResponseCode.BILLING_UNAVAILABLE,
        BillingResponseCode.FEATURE_NOT_SUPPORTED ->
            "Google Play Billing is not available on this device."
        BillingResponseCode.SERVICE_UNAVAILABLE,
        BillingResponseCode.NETWORK_ERROR,
        BillingResponseCode.SERVICE_DISCONNECTED ->
            "Could not reach Google Play. Check your internet connection and try again."
        BillingResponseCode.ITEM_UNAVAILABLE ->
            "This coffee tier is currently unavailable on Google Play."
        BillingResponseCode.ITEM_ALREADY_OWNED ->
            "Finishing a previous tip, please try again in a moment."
        BillingResponseCode.DEVELOPER_ERROR ->
            "Google Play could not start this tip right now."
        else ->
            "Something went wrong with Google Play. Please try again."
    }
}
