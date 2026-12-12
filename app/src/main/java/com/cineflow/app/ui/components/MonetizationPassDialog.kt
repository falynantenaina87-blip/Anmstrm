package com.cineflow.app.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cineflow.app.data.local.MonetizationPassManager
import com.cineflow.app.data.local.PassGatedFeature
import com.cineflow.app.data.local.PassUnlockOutcome
import com.cineflow.app.data.repository.MonetizationConfig
import com.cineflow.app.ui.icons.CineFlowIcons

private val PassBg = Color(0xFF08090C)
private val PassSurface = Color(0xFF11131B)
private val PassBorder = Color(0xFF242938)
private val PassCrimson = Color(0xFFE11D48)
private val PassCrimsonBright = Color(0xFFF43F5E)
private val PassMuted = Color(0xFF94A3B8)

@Composable
fun MonetizationPassDialog(
    config: MonetizationConfig,
    feature: PassGatedFeature,
    onDismiss: () -> Unit,
    onUnlocked: () -> Unit
) {
    val context = LocalContext.current
    var hasOpenedLink by remember {
        mutableStateOf(MonetizationPassManager.hasPendingAttempt(context))
    }
    var codeInput by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val reasonLabel = when (feature) {
        PassGatedFeature.SEASON_BATCH -> "le téléchargement complet de la saison"
        PassGatedFeature.SUPER_SPEED -> "le mode Super Vitesse (débit max)"
        PassGatedFeature.SINGLE_DOWNLOAD -> "les téléchargements illimités"
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = PassSurface,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, PassBorder, RoundedCornerShape(20.dp))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        color = Color(0x28E11D48),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Box(
                            modifier = Modifier.padding(10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = CineFlowIcons.Bolt,
                                contentDescription = null,
                                tint = PassCrimsonBright,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Pass ${config.passDurationHours}h gratuit",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "Débloque $reasonLabel",
                            color = PassMuted,
                            fontSize = 12.sp
                        )
                    }
                }

                Surface(
                    color = PassBg,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, PassBorder, RoundedCornerShape(12.dp))
                ) {
                    Text(
                        text = "Soutenez l'application en validant 1 seul lien (${config.providerLabel}, ~10 sec). Vous obtenez ensuite un accès complet pendant ${config.passDurationHours} heures sans interruption.",
                        color = Color(0xFFE2E8F0),
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }

                Button(
                    onClick = {
                        errorMsg = null
                        val opened = MonetizationPassManager.beginPassAttempt(context, config.passShortlinkUrl)
                        if (opened) {
                            hasOpenedLink = true
                        } else {
                            errorMsg = "Impossible d'ouvrir le lien de validation dans le navigateur."
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PassCrimson),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = CineFlowIcons.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (hasOpenedLink) "Rouvrir le lien Pass ${config.passDurationHours}h"
                        else "Obtenir mon Pass ${config.passDurationHours}h (10s)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                if (hasOpenedLink) {
                    Text(
                        text = "Si le retour automatique ne s'est pas déclenché, collez le code affiché sur la page :",
                        color = PassMuted,
                        fontSize = 11.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { if (it.length <= 16) codeInput = it.uppercase() },
                            singleLine = true,
                            placeholder = { Text("AS-XXXXXX", color = Color(0xFF64748B), fontSize = 12.sp) },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = PassCrimson,
                                unfocusedBorderColor = PassBorder,
                                focusedTextColor = Color.White,
                                unfocusedTextColor = Color.White
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                when (val res = MonetizationPassManager.unlockWithCode(
                                    context = context,
                                    rawCode = codeInput,
                                    durationHours = config.passDurationHours,
                                    fromDeepLink = false
                                )) {
                                    is PassUnlockOutcome.Unlocked -> {
                                        Toast.makeText(
                                            context,
                                            "Pass ${res.durationHours}h activé !",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        onUnlocked()
                                    }
                                    is PassUnlockOutcome.Rejected -> {
                                        errorMsg = res.message
                                    }
                                }
                            },
                            enabled = codeInput.trim().length >= 6,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("Valider", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }

                if (!errorMsg.isNullOrBlank()) {
                    Text(
                        text = errorMsg.orEmpty(),
                        color = Color(0xFFFCA5A5),
                        fontSize = 11.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Plus tard", color = PassMuted, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
