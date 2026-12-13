package dev.lofrancolabs.pianopiano.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.LocalCafe
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.lofrancolabs.pianopiano.billing.TipJarStatus
import dev.lofrancolabs.pianopiano.billing.TipJarUiState
import dev.lofrancolabs.pianopiano.billing.TipOfferItem
import dev.lofrancolabs.pianopiano.billing.TipTier
import dev.lofrancolabs.pianopiano.ui.theme.PianoColors

@Composable
fun TipJarDialog(
    state: TipJarUiState,
    onPurchaseTier: (TipTier) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val isLoadingCatalog = state.status == TipJarStatus.LOADING
    val isPurchasing = state.status == TipJarStatus.PURCHASING

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = PianoColors.Surface,
            border = BorderStroke(1.dp, PianoColors.Border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(PianoColors.WarmGold.copy(alpha = 0.16f))
                            .border(1.dp, PianoColors.WarmGold.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LocalCafe,
                            contentDescription = null,
                            tint = PianoColors.WarmGold,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Buy Me a Coffee",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = PianoColors.WarmGold
                        )
                        Text(
                            text = "Optional Tip Jar • Free Forever",
                            style = MaterialTheme.typography.labelSmall,
                            color = PianoColors.TextMuted
                        )
                    }
                }

                Text(
                    text = "Piano Piano is free, ad-free, and keeps all audio on your device. If it helps your practice, you can leave a small tip via Google Play. All features stay free for everyone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = PianoColors.TextPrimary
                )

                if (state.status == TipJarStatus.THANK_YOU) {
                    val thanksMessage = state.lastThankedTier?.let { tier ->
                        "Thanks for the ${tier.title}! Your support helps keep Piano Piano going."
                    } ?: "Your support helps keep Piano Piano going."
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PianoColors.Emerald.copy(alpha = 0.14f))
                            .border(1.dp, PianoColors.Emerald.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = PianoColors.Emerald,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Thank you!",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = PianoColors.Emerald
                            )
                            Text(
                                text = thanksMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = PianoColors.TextPrimary
                            )
                        }
                    }
                }

                if (state.status == TipJarStatus.PENDING) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PianoColors.Amber.copy(alpha = 0.14f))
                            .border(1.dp, PianoColors.Amber.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = state.message ?: "Your tip is pending approval in Google Play. Thank you!",
                            style = MaterialTheme.typography.bodySmall,
                            color = PianoColors.TextPrimary
                        )
                    }
                }

                if (state.message != null && state.status != TipJarStatus.PENDING) {
                    val showRetry = !state.hasAnyAvailableTier ||
                        state.status == TipJarStatus.ERROR ||
                        state.status == TipJarStatus.UNAVAILABLE
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(PianoColors.SurfaceElevated)
                            .border(1.dp, PianoColors.Amber.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = PianoColors.TextMuted,
                            modifier = Modifier.weight(1f)
                        )
                        if (showRetry) {
                            TextButton(onClick = onRetry) {
                                Text(
                                    text = "Retry",
                                    color = PianoColors.WarmGold,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.tiers.forEach { offer ->
                        val isBusyThisTier = isLoadingCatalog ||
                            (isPurchasing && state.purchasingProductId == offer.tier.productId)
                        val canTap = offer.isAvailable && !isLoadingCatalog && !isPurchasing
                        TipTierRow(
                            offer = offer,
                            isBusy = isBusyThisTier,
                            enabled = canTap,
                            onClick = { onPurchaseTier(offer.tier) }
                        )
                    }
                }

                Text(
                    text = "Processed securely by Google Play",
                    style = MaterialTheme.typography.labelSmall,
                    color = PianoColors.TextMuted,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = PianoColors.WarmGold,
                        contentColor = PianoColors.Background
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Done", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun TipTierRow(
    offer: TipOfferItem,
    isBusy: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val isFeatured = offer.tier == TipTier.CAPPUCCINO && offer.isAvailable
    val bgColor = when {
        isBusy -> PianoColors.WarmGold.copy(alpha = 0.14f)
        isFeatured -> PianoColors.WarmGold.copy(alpha = 0.09f)
        else -> PianoColors.SurfaceElevated
    }
    val borderColor = when {
        isBusy -> PianoColors.WarmGold
        isFeatured -> PianoColors.WarmGold.copy(alpha = 0.45f)
        else -> PianoColors.Border
    }
    val iconTint = if (offer.isAvailable || isBusy) {
        PianoColors.WarmGold
    } else {
        PianoColors.TextMuted.copy(alpha = 0.55f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.width(54.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            repeat(offer.tier.cupCount) {
                Icon(
                    imageVector = Icons.Rounded.LocalCafe,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = offer.tier.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (offer.isAvailable || isBusy) PianoColors.TextPrimary else PianoColors.TextMuted
            )
            Text(
                text = offer.tier.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = PianoColors.TextMuted
            )
        }

        Spacer(modifier = Modifier.width(4.dp))

        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(
                    if (offer.isAvailable) PianoColors.WarmGold.copy(alpha = 0.16f)
                    else PianoColors.Background
                )
                .border(
                    1.dp,
                    if (offer.isAvailable) PianoColors.WarmGold.copy(alpha = 0.5f)
                    else PianoColors.Border,
                    RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                isBusy -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = PianoColors.WarmGold
                    )
                }
                offer.formattedPrice != null -> {
                    Text(
                        text = offer.formattedPrice,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = PianoColors.WarmGold
                    )
                }
                else -> {
                    Text(
                        text = "\u2014",
                        style = MaterialTheme.typography.labelLarge,
                        color = PianoColors.TextMuted
                    )
                }
            }
        }
    }
}
