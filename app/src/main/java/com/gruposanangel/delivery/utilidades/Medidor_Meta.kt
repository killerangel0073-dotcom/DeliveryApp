package com.gruposanangel.delivery.utilidades

import android.content.Context
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoGraph
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gruposanangel.delivery.ui.theme.*
import java.text.NumberFormat
import java.util.*

/**
 * Lógica de persistencia de metas
 */
class PreferenciasMetas(context: Context) {
    private val prefs = context.getSharedPreferences("metas_prefs", Context.MODE_PRIVATE)
    private val sdf = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    fun obtenerValores(metaDefault: Double, clientesDefault: Int): Pair<Double, Int> {
        val fechaHoy = sdf.format(Date())
        val ultimaFecha = prefs.getString("ultima_fecha", "")
        if (fechaHoy != ultimaFecha) return Pair(metaDefault, clientesDefault)

        val meta = prefs.getFloat("meta_guardada", metaDefault.toFloat()).toDouble()
        val clientes = prefs.getInt("clientes_guardados", clientesDefault)
        return Pair(meta, clientes)
    }

    fun guardarValores(meta: Double, clientes: Int) {
        val fechaHoy = sdf.format(Date())
        prefs.edit().apply {
            putString("ultima_fecha", fechaHoy)
            putFloat("meta_guardada", meta.toFloat())
            putInt("clientes_guardados", clientes)
            apply()
        }
    }
}

@Composable
fun MedidorDeMetaPremium(
    metaDelDia: Double,
    totalClientes: Int,
    clientesVisitados: Int,
    avance: Double,
    numDias: Int = 1,
    isLoading: Boolean = false,
    onUpdateMeta: ((Double) -> Unit)? = null,
    onUpdateClientes: ((Int) -> Unit)? = null,
    permitirEditarMeta: Boolean = false,
    onCalendarClick: (() -> Unit)? = null,
    fechaInicio: Long? = null,
    fechaFin: Long? = null,
    esMetaInteligente: Boolean = false,   // 🎯 Muestra la etiqueta "META INTELIGENTE"
    metaCalculando: Boolean = false       // 🎯 Meta aún resolviéndose
) {
    val currencyFormat = remember { NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-MX")) }
    val haptic = LocalHapticFeedback.current
    val isPreview = LocalInspectionMode.current
    var showMetaDialog by remember { mutableStateOf(false) }
    var showClientesDialog by remember { mutableStateOf(false) }

    val esLogrado = avance >= metaDelDia && !isLoading && !metaCalculando && metaDelDia > 0
    val estaCalculando = isLoading || metaCalculando

    // Entrada suave de la tarjeta hero
    var visible by remember { mutableStateOf(isPreview) }
    LaunchedEffect(Unit) { visible = true }
    val enterScale by animateFloatAsState(
        targetValue = if (visible) 1f else 0.96f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "medidorEnterScale"
    )
    val enterAlpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(260, easing = FastOutSlowInEasing),
        label = "medidorEnterAlpha"
    )

    // --- LÓGICA DE TÍTULO DINÁMICO ---
    val tituloLabel = remember(fechaInicio, fechaFin, esLogrado, numDias) {
        if (esLogrado) return@remember "¡META ALCANZADA!"

        if (fechaInicio == null || fechaFin == null || fechaInicio == 0L) {
            return@remember if (numDias > 1) "PROGRESO DEL PERIODO" else "PROGRESO DEL DÍA"
        }

        val calInicio = Calendar.getInstance().apply { timeInMillis = fechaInicio }
        val calFin = Calendar.getInstance().apply { timeInMillis = fechaFin }
        val calHoy = Calendar.getInstance()

        val esMismoDia = calInicio.get(Calendar.YEAR) == calFin.get(Calendar.YEAR) &&
            calInicio.get(Calendar.DAY_OF_YEAR) == calFin.get(Calendar.DAY_OF_YEAR)

        if (esMismoDia) {
            val esHoy = calInicio.get(Calendar.YEAR) == calHoy.get(Calendar.YEAR) &&
                calInicio.get(Calendar.DAY_OF_YEAR) == calHoy.get(Calendar.DAY_OF_YEAR)

            if (esHoy) "VENTA DEL DÍA"
            else {
                val sdfDia = java.text.SimpleDateFormat("EEEE d 'de' MMMM", Locale.forLanguageTag("es-MX"))
                sdfDia.format(calInicio.time).lowercase().replaceFirstChar { it.uppercase() }
            }
        } else {
            val sdfPeriodo = java.text.SimpleDateFormat("d 'de' MMM", Locale.forLanguageTag("es-MX"))
            val inicioStr = sdfPeriodo.format(calInicio.time).replace(".", "")
            val finStr = sdfPeriodo.format(calFin.time).replace(".", "")
            "$inicioStr al $finStr".uppercase()
        }
    }

    // --- ANIMACIONES ---
    val infiniteTransition = rememberInfiniteTransition(label = "premiumEffects")

    // 1. Sheen (Brillo diagonal sutil y elegante)
    val lightSheenProgress by infiniteTransition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, delayMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sheen"
    )

    // 2. Haz de luz giratorio alrededor de la tarjeta mientras calcula o al lograr meta
    val beamAngle by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "medidorBeamAngle"
    )

    // 3. Respiración enérgica en anillo de porcentaje cuando se alcanza la meta
    val breathingScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath"
    )

    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glow"
    )

    val beamAlpha by animateFloatAsState(
        targetValue = if (estaCalculando || esLogrado) 1f else 0f,
        animationSpec = tween(280),
        label = "medidorBeamAlpha"
    )
    val framePadding by animateDpAsState(
        targetValue = if (estaCalculando || esLogrado) 2.5.dp else 0.dp,
        animationSpec = tween(240),
        label = "medidorFramePadding"
    )

    val beamColors = remember(esLogrado) {
        if (esLogrado) {
            listOf(
                Color.Transparent,
                Color(0xFFFFD54F).copy(alpha = 0.40f),
                Color(0xFFFFF59D),
                Color.White,
                Color(0xFFFFB74D),
                Color.Transparent,
                Color.Transparent
            )
        } else {
            listOf(
                Color.Transparent,
                DelisaRed.copy(alpha = 0.35f),
                Color(0xFFFF5252),
                Color(0xFFFFB74D),
                Color.White.copy(alpha = 0.95f),
                Color(0xFFFF5252),
                DelisaRed.copy(alpha = 0.25f),
                Color.Transparent,
                Color.Transparent,
                Color.Transparent
            )
        }
    }

    val porcentajeReal = if (metaDelDia > 0) (avance / metaDelDia).toFloat() else 0f
    val animatedProgress by animateFloatAsState(
        targetValue = porcentajeReal.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 950, easing = FastOutSlowInEasing),
        label = "progreso"
    )

    val falta = (metaDelDia - avance).coerceAtLeast(0.0)
    val ticketPromedio = if (clientesVisitados > 0) avance / clientesVisitados else 0.0
    val totalFaltantes = (totalClientes - clientesVisitados).coerceAtLeast(0)
    val ticketNecesario = if (totalFaltantes > 0) falta / totalFaltantes else 0.0

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = enterScale
                scaleY = enterScale
                alpha = enterAlpha
            }
            .shadow(
                elevation = if (esLogrado) 16.dp else 10.dp,
                shape = RoundedCornerShape(26.dp),
                ambientColor = DelisaRed.copy(alpha = if (esLogrado) 0.65f else 0.45f),
                spotColor = DelisaRed.copy(alpha = if (esLogrado) 0.65f else 0.45f)
            )
            .clip(RoundedCornerShape(26.dp))
            .background(DelisaRedDark)
    ) {
        // ✨ Halo luminoso giratorio en el borde mientras calcula la meta o cuando se alcanza
        if (beamAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        alpha = beamAlpha
                        rotationZ = beamAngle
                        scaleX = 2.6f
                        scaleY = 2.6f
                    }
                    .background(Brush.sweepGradient(beamColors))
            )
        }

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(framePadding),
            shape = RoundedCornerShape(if (estaCalculando || esLogrado) 24.dp else 26.dp),
            color = DelisaRed
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawWithContent {
                        // FONDO BASE DEGRADADO
                        val gradient = if (esLogrado) {
                            Brush.linearGradient(
                                colors = listOf(Color(0xFFE30613), Color(0xFFB71C1C), Color(0xFF7F0000)),
                                start = Offset(0f, 0f),
                                end = Offset(size.width, size.height)
                            )
                        } else {
                            Brush.linearGradient(
                                colors = listOf(DelisaRed, DelisaRedDark),
                                start = Offset(0f, 0f),
                                end = Offset(size.width, size.height)
                            )
                        }
                        drawRect(brush = gradient)

                        // ✨ REFLEXIÓN DE LUZ DIAGONAL (sutil en modo normal, intensa cuando se alcanza la meta)
                        val sheenWidth = size.width * 0.42f
                        val startX = size.width * lightSheenProgress
                        val peakAlpha = if (esLogrado) 0.28f else 0.09f
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    Color.White.copy(alpha = peakAlpha * 0.35f),
                                    Color.White.copy(alpha = peakAlpha),
                                    Color.White.copy(alpha = peakAlpha * 0.35f),
                                    Color.Transparent
                                ),
                                start = Offset(startX, 0f),
                                end = Offset(startX + sheenWidth, size.height)
                            )
                        )

                        drawContent()
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Column {
                    // HEADER
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            AnimatedContent(
                                targetState = tituloLabel,
                                transitionSpec = {
                                    (fadeIn(tween(220)) + slideInVertically { -it / 3 })
                                        .togetherWith(fadeOut(tween(150)) + slideOutVertically { it / 3 })
                                },
                                label = "tituloMetaAnim"
                            ) { label ->
                                Text(
                                    text = label,
                                    color = Color.White.copy(alpha = 0.85f),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 1.1.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            AnimatedContent(
                                targetState = avance,
                                transitionSpec = {
                                    (slideInVertically { height -> height } + fadeIn() togetherWith
                                        slideOutVertically { height -> -height } + fadeOut()).using(SizeTransform(clip = false))
                                },
                                label = "montoAnim"
                            ) { targetAvance ->
                                Text(
                                    text = currencyFormat.format(targetAvance),
                                    color = Color.White,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = androidx.compose.ui.text.TextStyle(
                                        shadow = if (esLogrado) Shadow(
                                            color = Color.Black.copy(alpha = 0.4f),
                                            offset = Offset(0f, 4f),
                                            blurRadius = 8f
                                        ) else null
                                    )
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Anillo de porcentaje animado
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.scale(if (esLogrado) breathingScale else 1f)
                            ) {
                                Canvas(modifier = Modifier.size(54.dp)) {
                                    drawArc(
                                        color = Color.White.copy(alpha = 0.22f),
                                        startAngle = 0f,
                                        sweepAngle = 360f,
                                        useCenter = false,
                                        style = Stroke(width = 6.5f)
                                    )
                                    drawArc(
                                        color = Color.White,
                                        startAngle = -90f,
                                        sweepAngle = 360f * animatedProgress,
                                        useCenter = false,
                                        style = Stroke(width = 6.5f, cap = StrokeCap.Round)
                                    )
                                    if (esLogrado) {
                                        drawArc(
                                            color = Color.White.copy(alpha = glowAlpha * 0.45f),
                                            startAngle = 0f,
                                            sweepAngle = 360f,
                                            useCenter = false,
                                            style = Stroke(width = 12f)
                                        )
                                    }
                                }
                                AnimatedContent(
                                    targetState = (porcentajeReal * 100).toInt(),
                                    transitionSpec = {
                                        (slideInVertically { height -> height } + fadeIn() togetherWith
                                            slideOutVertically { height -> -height } + fadeOut()).using(SizeTransform(clip = false))
                                    },
                                    label = "pctAnim"
                                ) { targetPct ->
                                    Text(
                                        text = "$targetPct%",
                                        color = Color.White,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Black
                                    )
                                }
                            }

                            if (onCalendarClick != null) {
                                val calInteraction = remember { MutableInteractionSource() }
                                val calPressed by calInteraction.collectIsPressedAsState()
                                val calScale by animateFloatAsState(
                                    targetValue = if (calPressed) 0.86f else 1f,
                                    animationSpec = spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium),
                                    label = "calBtnScale"
                                )
                                Surface(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onCalendarClick()
                                    },
                                    interactionSource = calInteraction,
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = if (calPressed) 0.28f else 0.16f),
                                    modifier = Modifier
                                        .size(36.dp)
                                        .graphicsLayer {
                                            scaleX = calScale
                                            scaleY = calScale
                                        }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.CalendarMonth,
                                            contentDescription = "Calendario",
                                            tint = Color.White,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val etiquetaMeta = when {
                                metaCalculando -> "META INTELIGENTE: calculando..."
                                esMetaInteligente -> "META INTELIGENTE: ${currencyFormat.format(metaDelDia)}"
                                metaDelDia <= 0.0 && !permitirEditarMeta -> "META INTELIGENTE: Sin meta hoy"
                                else -> "META: ${currencyFormat.format(metaDelDia)}"
                            }
                            if (permitirEditarMeta && onUpdateMeta != null) {
                                Box(modifier = Modifier.clickable { showMetaDialog = true }) {
                                    Text(
                                        text = etiquetaMeta,
                                        color = Color.White,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f, fill = false)
                                ) {
                                    if (esMetaInteligente || metaCalculando || metaDelDia <= 0.0) {
                                        Icon(
                                            imageVector = Icons.Default.AutoGraph,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = if (metaCalculando) glowAlpha else 1f),
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(Modifier.width(5.dp))
                                    }
                                    Text(
                                        text = etiquetaMeta,
                                        color = Color.White.copy(alpha = if (metaCalculando) (0.72f + glowAlpha * 0.28f) else 1f),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!metaCalculando && metaDelDia > 0.0) {
                                Spacer(Modifier.width(8.dp))
                                AnimatedContent(
                                    targetState = "FALTA: ${currencyFormat.format(falta)}",
                                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                                    label = "faltaAnim"
                                ) { txtFalta ->
                                    Text(
                                        text = txtFalta,
                                        color = Color.White.copy(alpha = 0.92f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(7.dp))

                        // Barra de progreso con brillo en la punta
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(12.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.22f))
                        ) {
                            if (animatedProgress > 0.005f) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(animatedProgress)
                                        .fillMaxHeight()
                                        .clip(CircleShape)
                                        .background(
                                            Brush.horizontalGradient(
                                                listOf(
                                                    Color.White.copy(alpha = 0.72f),
                                                    Color.White,
                                                    Color(0xFFFFF8E1)
                                                )
                                            )
                                        )
                                ) {
                                    // Destello luminoso en la punta de avance
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterEnd)
                                            .padding(end = 2.dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color.White.copy(alpha = glowAlpha))
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White.copy(alpha = 0.13f))
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (permitirEditarMeta && onUpdateClientes != null) {
                            Box(modifier = Modifier.weight(1f).clickable { showClientesDialog = true }) {
                                StatItem("CLIENTES", "$clientesVisitados/$totalClientes")
                            }
                        } else {
                            Box(modifier = Modifier.weight(1f)) {
                                StatItem("CLIENTES", "$clientesVisitados/$totalClientes")
                            }
                        }
                        Box(modifier = Modifier.width(1.dp).height(20.dp).background(Color.White.copy(alpha = 0.22f)))
                        Box(modifier = Modifier.weight(1f)) {
                            StatItem("TICKET PROM.", currencyFormat.format(ticketPromedio))
                        }
                        Box(modifier = Modifier.width(1.dp).height(20.dp).background(Color.White.copy(alpha = 0.22f)))
                        Box(modifier = Modifier.weight(1f)) {
                            if (esLogrado) StatItem("ESTADO", "LOGRADO")
                            else StatItem("OBJETIVO", if (metaCalculando) "..." else currencyFormat.format(ticketNecesario))
                        }
                    }
                }
            }
        }
    }

    if (permitirEditarMeta && showMetaDialog && onUpdateMeta != null) {
        EditValueDialog("Ajustar Meta", metaDelDia.toString(), { showMetaDialog = false }) {
            onUpdateMeta(it.toDoubleOrNull() ?: metaDelDia); showMetaDialog = false
        }
    }
    if (permitirEditarMeta && showClientesDialog && onUpdateClientes != null) {
        EditValueDialog("Total Clientes", totalClientes.toString(), { showClientesDialog = false }) {
            onUpdateClientes(it.toDoubleOrNull()?.toInt() ?: totalClientes); showClientesDialog = false
        }
    }
}

@Composable
fun StatItem(label: String, value: String) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            color = Color.White.copy(alpha = 0.80f),
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(2.dp))
        AnimatedContent(
            targetState = value,
            transitionSpec = {
                (slideInVertically { it / 2 } + fadeIn(tween(180)))
                    .togetherWith(slideOutVertically { -it / 2 } + fadeOut(tween(140)))
            },
            label = "statValueAnim"
        ) { targetVal ->
            Text(
                text = targetVal,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditValueDialog(
    title: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val esDinero = title.contains("Meta", true)
    var text by remember {
        mutableStateOf(
            if (esDinero) String.format("%.0f", (initialValue.toDoubleOrNull() ?: 0.0) * 100)
            else initialValue.replace(Regex("[^0-9]"), "")
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(title, color = DelisaRed, fontSize = 22.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        val onlyDigits = it.filter { c -> c.isDigit() }
                        if (onlyDigits.length <= 9) text = onlyDigits
                    },
                    visualTransformation = if (esDinero) MoneyVisualTransformation() else VisualTransformation.None,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurface),
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = DelisaRed, cursorColor = DelisaRed)
                )
            }
        },
        confirmButton = {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("CANCELAR", color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold) }
                Button(onClick = {
                    val finalVal = if (esDinero) (text.toDoubleOrNull() ?: 0.0) / 100.0 else (text.toDoubleOrNull() ?: 0.0)
                    onConfirm(finalVal.toString())
                }, colors = ButtonDefaults.buttonColors(containerColor = DelisaRed), shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1.2f)) {
                    Text("GUARDAR", fontWeight = FontWeight.Black, color = Color.White)
                }
            }
        }
    )
}

class MoneyVisualTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val input = text.text
        val doubleValue = input.toDoubleOrNull() ?: 0.0
        val formatted = NumberFormat.getCurrencyInstance(Locale("es", "MX")).format(doubleValue / 100.0)
        return TransformedText(AnnotatedString(formatted), object : OffsetMapping {
            override fun originalToTransformed(offset: Int): Int = formatted.length
            override fun transformedToOriginal(offset: Int): Int = input.length
        })
    }
}
