package dev.lofrancolabs.pianopiano.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.consumePurchase
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class TipJarBillingManager(
    context: Context,
    private val scope: CoroutineScope,
    private val hasPendingTipPurchase: () -> Boolean,
    private val setPendingTipPurchase: (Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private val _uiState = MutableStateFlow(TipJarUiState())
    val uiState: StateFlow<TipJarUiState> = _uiState.asStateFlow()

    private val productDetailsById = ConcurrentHashMap<String, ProductDetails>()
    private val offerTokenById = ConcurrentHashMap<String, String>()
    private val consumingTokens = Collections.synchronizedSet(HashSet<String>())
    private val isConnecting = AtomicBoolean(false)

    @Volatile
    private var clientInitialized = false

    @Volatile
    private var dialogVisible = false

    private val purchasesUpdatedListener = PurchasesUpdatedListener { billingResult, purchases ->
        handlePurchasesUpdated(billingResult, purchases)
    }

    private val billingClient: BillingClient by lazy {
        clientInitialized = true
        BillingClient.newBuilder(appContext)
            .setListener(purchasesUpdatedListener)
            .enablePendingPurchases(
                PendingPurchasesParams.newBuilder()
                    .enableOneTimeProducts()
                    .build()
            )
            .enableAutoServiceReconnection()
            .build()
    }

    fun openAndRefresh() {
        dialogVisible = true
        _uiState.update { state ->
            val nextStatus = when (state.status) {
                TipJarStatus.THANK_YOU, TipJarStatus.PENDING -> state.status
                TipJarStatus.READY -> if (state.hasAnyAvailableTier) TipJarStatus.READY else TipJarStatus.LOADING
                else -> TipJarStatus.LOADING
            }
            state.copy(
                status = nextStatus,
                message = if (nextStatus == TipJarStatus.PENDING) state.message else null
            )
        }
        ensureConnectedAndRun(showErrors = true) {
            queryProducts()
            queryAndConsumeExistingPurchases(showThankYouOnConsume = false)
        }
    }

    fun onDialogDismissed() {
        dialogVisible = false
        _uiState.update { state ->
            when (state.status) {
                TipJarStatus.THANK_YOU, TipJarStatus.ERROR -> state.copy(
                    status = if (state.hasAnyAvailableTier) TipJarStatus.READY else TipJarStatus.IDLE,
                    purchasingProductId = null,
                    message = null
                )
                else -> state
            }
        }
    }

    fun onResume() {
        if (!clientInitialized && !hasPendingTipPurchase()) return
        ensureConnectedAndRun(showErrors = false) {
            queryAndConsumeExistingPurchases(showThankYouOnConsume = dialogVisible)
        }
    }

    fun launchPurchase(activity: Activity, tier: TipTier) {
        val productDetails = productDetailsById[tier.productId]
        if (productDetails == null) {
            openAndRefresh()
            return
        }

        val detailsParamsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(productDetails)
        offerTokenById[tier.productId]?.takeIf { it.isNotBlank() }?.let { token ->
            detailsParamsBuilder.setOfferToken(token)
        }

        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(detailsParamsBuilder.build()))
            .build()

        _uiState.update {
            it.copy(
                status = TipJarStatus.PURCHASING,
                purchasingProductId = tier.productId,
                message = null
            )
        }

        val launchResult = billingClient.launchBillingFlow(activity, flowParams)
        when (launchResult.responseCode) {
            BillingResponseCode.OK -> {
                setPendingTipPurchase(true)
            }
            BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _uiState.update {
                    it.copy(
                        status = TipJarStatus.READY,
                        purchasingProductId = null,
                        message = TipJarCatalog.formatBillingErrorMessage(launchResult.responseCode)
                    )
                }
                scope.launch {
                    queryAndConsumeExistingPurchases(showThankYouOnConsume = false)
                }
            }
            else -> {
                _uiState.update { state ->
                    state.copy(
                        status = if (state.hasAnyAvailableTier) TipJarStatus.READY else TipJarStatus.ERROR,
                        purchasingProductId = null,
                        message = TipJarCatalog.formatBillingErrorMessage(launchResult.responseCode)
                    )
                }
            }
        }
    }

    fun release() {
        if (clientInitialized) {
            billingClient.endConnection()
        }
    }

    private fun ensureConnectedAndRun(showErrors: Boolean, onConnected: suspend () -> Unit) {
        val client = billingClient
        if (client.isReady) {
            scope.launch { onConnected() }
            return
        }
        if (!isConnecting.compareAndSet(false, true)) {
            return
        }

        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                isConnecting.set(false)
                if (billingResult.responseCode == BillingResponseCode.OK) {
                    scope.launch { onConnected() }
                } else if (showErrors) {
                    _uiState.update { state ->
                        TipJarCatalog.reduceProductLoadResult(
                            current = state,
                            responseCode = billingResult.responseCode,
                            fetchedOffers = emptyList()
                        )
                    }
                }
            }

            override fun onBillingServiceDisconnected() {
                isConnecting.set(false)
            }
        })
    }

    private suspend fun queryProducts() {
        val productList = TipTier.entries.map { tier ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(tier.productId)
                .setProductType(BillingClient.ProductType.INAPP)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(productList)
            .build()

        val result = withContext(Dispatchers.IO) {
            billingClient.queryProductDetails(params)
        }

        if (result.billingResult.responseCode == BillingResponseCode.OK) {
            val detailsList = result.productDetailsList.orEmpty()
            val fetchedOffers = ArrayList<TipProductOffer>(detailsList.size)
            productDetailsById.clear()
            offerTokenById.clear()

            for (details in detailsList) {
                val offer = selectPrimaryOffer(details) ?: continue
                val price = offer.formattedPrice
                if (price.isBlank()) continue
                val token = offer.offerToken?.takeIf { it.isNotBlank() }

                productDetailsById[details.productId] = details
                if (token != null) {
                    offerTokenById[details.productId] = token
                }
                fetchedOffers.add(
                    TipProductOffer(
                        productId = details.productId,
                        formattedPrice = price,
                        offerToken = token
                    )
                )
            }

            _uiState.update { state ->
                TipJarCatalog.reduceProductLoadResult(
                    current = state,
                    responseCode = result.billingResult.responseCode,
                    fetchedOffers = fetchedOffers
                )
            }
        } else {
            _uiState.update { state ->
                TipJarCatalog.reduceProductLoadResult(
                    current = state,
                    responseCode = result.billingResult.responseCode,
                    fetchedOffers = emptyList()
                )
            }
        }
    }

    private fun selectPrimaryOffer(details: ProductDetails): ProductDetails.OneTimePurchaseOfferDetails? {
        val offers = details.oneTimePurchaseOfferDetailsList
        if (!offers.isNullOrEmpty()) {
            val standardBuy = offers.firstOrNull {
                it.rentalDetails == null && it.preorderDetails == null && it.formattedPrice.isNotBlank()
            }
            return standardBuy ?: offers.firstOrNull { it.formattedPrice.isNotBlank() }
        }
        return details.oneTimePurchaseOfferDetails
    }

    private fun handlePurchasesUpdated(billingResult: BillingResult, purchases: List<Purchase>?) {
        when (billingResult.responseCode) {
            BillingResponseCode.OK -> {
                val tipPurchases = purchases.orEmpty().filter { purchase ->
                    purchase.productsList.any { it.productId in TipTier.allProductIds }
                }
                if (tipPurchases.isEmpty()) {
                    _uiState.update { state ->
                        state.copy(
                            status = if (state.hasAnyAvailableTier) TipJarStatus.READY else state.status,
                            purchasingProductId = null
                        )
                    }
                    return
                }
                for (purchase in tipPurchases) {
                    when (purchase.purchaseState) {
                        Purchase.PurchaseState.PURCHASED -> {
                            scope.launch {
                                consumeTipPurchase(purchase, showThankYou = true)
                            }
                        }
                        Purchase.PurchaseState.PENDING -> {
                            setPendingTipPurchase(true)
                            _uiState.update {
                                it.copy(
                                    status = TipJarStatus.PENDING,
                                    purchasingProductId = null,
                                    message = "Your tip is pending approval in Google Play. Thank you!"
                                )
                            }
                        }
                        else -> Unit
                    }
                }
            }
            BillingResponseCode.USER_CANCELED -> {
                _uiState.update { state ->
                    state.copy(
                        status = if (state.hasAnyAvailableTier) TipJarStatus.READY else TipJarStatus.UNAVAILABLE,
                        purchasingProductId = null,
                        message = null
                    )
                }
            }
            BillingResponseCode.ITEM_ALREADY_OWNED -> {
                _uiState.update { state ->
                    state.copy(
                        status = if (state.hasAnyAvailableTier) TipJarStatus.READY else TipJarStatus.ERROR,
                        purchasingProductId = null,
                        message = TipJarCatalog.formatBillingErrorMessage(billingResult.responseCode)
                    )
                }
                scope.launch {
                    queryAndConsumeExistingPurchases(showThankYouOnConsume = false)
                }
            }
            else -> {
                _uiState.update { state ->
                    state.copy(
                        status = if (state.hasAnyAvailableTier) TipJarStatus.READY else TipJarStatus.ERROR,
                        purchasingProductId = null,
                        message = TipJarCatalog.formatBillingErrorMessage(billingResult.responseCode)
                    )
                }
            }
        }
    }

    private suspend fun queryAndConsumeExistingPurchases(showThankYouOnConsume: Boolean) {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        val result = withContext(Dispatchers.IO) {
            billingClient.queryPurchasesAsync(params)
        }
        if (result.billingResult.responseCode != BillingResponseCode.OK) {
            return
        }

        val tipPurchases = result.purchasesList.filter { purchase ->
            purchase.productsList.any { it.productId in TipTier.allProductIds }
        }
        if (tipPurchases.isEmpty()) {
            setPendingTipPurchase(false)
            return
        }

        var hasRemainingPending = false
        for (purchase in tipPurchases) {
            when (purchase.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> {
                    val consumed = consumeTipPurchase(purchase, showThankYou = showThankYouOnConsume)
                    if (!consumed) hasRemainingPending = true
                }
                Purchase.PurchaseState.PENDING -> {
                    hasRemainingPending = true
                }
                else -> Unit
            }
        }
        setPendingTipPurchase(hasRemainingPending)
    }

    private suspend fun consumeTipPurchase(purchase: Purchase, showThankYou: Boolean): Boolean {
        val token = purchase.purchaseToken
        if (!consumingTokens.add(token)) {
            return true
        }
        return try {
            val consumeParams = ConsumeParams.newBuilder()
                .setPurchaseToken(token)
                .build()
            val consumeResult = withContext(Dispatchers.IO) {
                billingClient.consumePurchase(consumeParams)
            }
            if (consumeResult.billingResult.responseCode == BillingResponseCode.OK) {
                setPendingTipPurchase(false)
                val tier = purchase.productsList.firstNotNullOfOrNull { TipTier.fromProductId(it.productId) }
                if (showThankYou) {
                    _uiState.update {
                        it.copy(
                            status = TipJarStatus.THANK_YOU,
                            lastThankedTier = tier,
                            purchasingProductId = null,
                            message = null
                        )
                    }
                } else {
                    _uiState.update { state ->
                        if (state.status == TipJarStatus.PURCHASING || state.status == TipJarStatus.PENDING) {
                            state.copy(
                                status = if (state.hasAnyAvailableTier) TipJarStatus.READY else state.status,
                                purchasingProductId = null,
                                message = null
                            )
                        } else {
                            state
                        }
                    }
                }
                true
            } else {
                setPendingTipPurchase(true)
                if (showThankYou) {
                    _uiState.update { state ->
                        state.copy(
                            status = if (state.hasAnyAvailableTier) TipJarStatus.READY else TipJarStatus.ERROR,
                            purchasingProductId = null,
                            message = "Your tip went through, but Google Play could not confirm it yet. Reopen the app shortly to finish."
                        )
                    }
                }
                false
            }
        } finally {
            consumingTokens.remove(token)
        }
    }
}
