package com.cineflow.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.cineflow.app.ui.theme.LocalAnimstreamTheme
import kotlinx.coroutines.launch

@Composable
fun AppRatingDialog(
    onSubmit: suspend (stars: Int, comment: String) -> Unit,
    onLater: () -> Unit
) {
    val theme = LocalAnimstreamTheme.current
    val scope = rememberCoroutineScope()
    var stars by remember { mutableIntStateOf(0) }
    var comment by remember { mutableStateOf("") }
    var isSubmitting by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val label = when (stars) {
        1 -> "À améliorer"
        2 -> "Moyen"
        3 -> "Sympa"
        4 -> "Très bien"
        5 -> "Excellent !"
        else -> "Touchez une étoile pour noter"
    }

    Dialog(onDismissRequest = { if (!isSubmitting) onLater() }) {
        Surface(
            color = theme.surface,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, theme.textOnSurface.copy(alpha = 0.16f), RoundedCornerShape(24.dp))
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (submitted) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = theme.gold,
                        modifier = Modifier.size(44.dp)
                    )
                    Text(
                        text = "Merci pour votre note !",
                        color = theme.textOnSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Votre avis aide l'équipe à améliorer Animstream.",
                        color = theme.textOnSurface.copy(alpha = 0.72f),
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center
                    )
                    Button(
                        onClick = onLater,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = theme.accent,
                            contentColor = theme.textOnAccent
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Fermer", fontWeight = FontWeight.Bold)
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Que pensez-vous d'Animstream ?",
                            color = theme.textOnSurface,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Votre note reste privée pour l'équipe",
                            color = theme.textOnSurface.copy(alpha = 0.65f),
                            fontSize = 12.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        (1..5).forEach { n ->
                            IconButton(
                                onClick = {
                                    stars = n
                                    errorMsg = null
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Star,
                                    contentDescription = "$n étoile(s)",
                                    tint = if (n <= stars) theme.gold else theme.textOnSurface.copy(alpha = 0.22f),
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = label,
                        color = theme.gold,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )

                    OutlinedTextField(
                        value = comment,
                        onValueChange = { if (it.length <= 500) comment = it },
                        placeholder = { Text("Un commentaire ? (optionnel)", fontSize = 12.sp) },
                        maxLines = 4,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp)
                    )

                    errorMsg?.let {
                        Text(
                            text = it,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onLater, enabled = !isSubmitting) {
                            Text("Plus tard", color = theme.textOnSurface.copy(alpha = 0.72f))
                        }
                        Spacer(Modifier.width(6.dp))
                        Button(
                            onClick = {
                                if (stars < 1) {
                                    errorMsg = "Choisissez entre 1 et 5 étoiles."
                                    return@Button
                                }
                                scope.launch {
                                    isSubmitting = true
                                    errorMsg = null
                                    runCatching { onSubmit(stars, comment) }
                                        .onSuccess { submitted = true }
                                        .onFailure {
                                            errorMsg = "Envoi impossible pour le moment."
                                        }
                                    isSubmitting = false
                                }
                            },
                            enabled = !isSubmitting && stars >= 1,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = theme.accent,
                                contentColor = theme.textOnAccent
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("Envoyer", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
