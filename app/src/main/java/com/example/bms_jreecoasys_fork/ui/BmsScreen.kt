package com.example.bms_jreecoasys_fork.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.ui.tooling.preview.Preview
import com.example.bms_jreecoasys_fork.ble.BleExplorerViewModel
import com.example.bms_jreecoasys_fork.ble.BmsProtocol
import com.example.bms_jreecoasys_fork.ble.BmsState
import com.example.bms_jreecoasys_fork.ui.theme.BMS_jreecoasys_forkTheme

// --- подсветка ячеек (min / max)
private val MinCellBg = Color(0xFFFFCDD2)
private val MinCellFg = Color(0xFFB71C1C)
private val MaxCellBg = Color(0xFFC8E6C9)
private val MaxCellFg = Color(0xFF1B5E20)

// --- шкала разброса
private val DeltaGoodBg = Color(0xFFC8E6C9)   // < 15 мВ
private val DeltaGoodFg = Color(0xFF1B5E20)
private val DeltaWarnBg = Color(0xFFFFF59D)   // 15..50 мВ
private val DeltaWarnFg = Color(0xFF8D6E00)
private val DeltaBadBg = Color(0xFFFFCDD2)    // > 50 мВ
private val DeltaBadFg = Color(0xFFB71C1C)

private const val DELTA_GOOD_MV = 15
private const val DELTA_WARN_MV = 50

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BmsScreen(vm: BleExplorerViewModel) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current

    val permissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }
    }
    var granted by remember { mutableStateOf(hasAllPermissions(context, permissions)) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted = hasAllPermissions(context, permissions) }

    // автоподключение при запуске — без сканирования
    LaunchedEffect(granted) {
        if (granted) vm.start() else launcher.launch(permissions)
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("BMS LTO 6S") }) },
        bottomBar = {
            Button(
                onClick = { vm.disconnect() },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .height(50.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                ),
            ) { Text("Отключиться", fontSize = 16.sp) }
        },
    ) { padding ->
        BmsContent(
            state = state,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
private fun BmsContent(
    state: BmsState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        StatusRow(state.connected, state.connecting, state.status)

        Spacer(Modifier.height(8.dp))

        val t = state.telemetry
        if (t != null) {
            // 1. ГЛАВНОЕ — разброс напряжений
            DeltaBlock(t.deltaMv)

            Spacer(Modifier.height(8.dp))

            // 2. напряжения ячеек (сетка 2×3, компактно)
            CellsCard(t)

            Spacer(Modifier.height(8.dp))

            // 3. остальные суммарные параметры
            SummaryCard(t)
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (state.connected) "ожидание данных…" else "нет данных",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun StatusRow(connected: Boolean, connecting: Boolean, status: String) {
    val dotColor = when {
        connected -> Color(0xFF2E7D32)
        connecting -> Color(0xFFF9A825)
        else -> Color(0xFF9E9E9E)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Spacer(Modifier.width(8.dp))
        Text(status, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Блок разброса — главный показатель на экране. */
@Composable
private fun DeltaBlock(deltaMv: Int) {
    val bg: Color
    val fg: Color
    val hint: String
    when {
        deltaMv < DELTA_GOOD_MV -> {
            bg = DeltaGoodBg; fg = DeltaGoodFg
            hint = "отлично — ячейки сбалансированы"
        }
        deltaMv <= DELTA_WARN_MV -> {
            bg = DeltaWarnBg; fg = DeltaWarnFg
            hint = "внимание — есть расхождение"
        }
        else -> {
            bg = DeltaBadBg; fg = DeltaBadFg
            hint = "плохо — требуется балансировка"
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = bg),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "РАЗБРОС НАПРЯЖЕНИЙ",
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp,
                color = fg,
            )
            Text(
                text = "$deltaMv мВ",
                fontSize = 46.sp,
                lineHeight = 52.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = fg,
                textAlign = TextAlign.Center,
            )
            Text(
                hint,
                fontSize = 12.sp,
                color = fg,
            )
            Text(
                "норма < $DELTA_GOOD_MV мВ  ·  допустимо $DELTA_GOOD_MV–$DELTA_WARN_MV мВ  ·  тревога > $DELTA_WARN_MV мВ",
                fontSize = 9.sp,
                color = fg.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Напряжения ячеек — компактная сетка 2 столбца × 3 ряда. */
@Composable
private fun CellsCard(t: BmsProtocol.Telemetry) {
    val minMv = t.cellMinMv
    val maxMv = t.cellMaxMv

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                "Напряжение ячеек",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))

            for (row in 0 until 3) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (col in 0 until 2) {
                        val idx = row * 2 + col
                        CellChip(
                            index = idx,
                            mv = t.cellsMv[idx],
                            isMin = t.cellsMv[idx] == minMv,
                            isMax = t.cellsMv[idx] == maxMv,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (row < 2) Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
private fun CellChip(
    index: Int,
    mv: Int,
    isMin: Boolean,
    isMax: Boolean,
    modifier: Modifier = Modifier,
) {
    val bg = when {
        isMax -> MaxCellBg
        isMin -> MinCellBg
        else -> MaterialTheme.colorScheme.surface
    }
    val fg = when {
        isMax -> MaxCellFg
        isMin -> MinCellFg
        else -> MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${index + 1}",
            fontSize = 13.sp,
            color = fg.copy(alpha = 0.7f),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.width(14.dp),
        )
        Text(
            "%.3f В".format(mv / 1000.0),
            fontFamily = FontFamily.Monospace,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = fg,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SummaryCard(t: BmsProtocol.Telemetry) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            SummaryRow("Сумма ячеек", "%.3f В".format(t.sumMv / 1000.0), bold = true)
            SummaryRow("Напряжение пакета", "%.2f В".format(t.packMv / 1000.0))
            SummaryRow(
                "Мин / Макс",
                "%.3f / %.3f В".format(t.cellMinMv / 1000.0, t.cellMaxMv / 1000.0),
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "t1  %.1f °C".format(t.temp1C),
                    fontSize = 21.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "t2  %.1f °C".format(t.temp2C),
                    fontSize = 21.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, bold: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

private fun hasAllPermissions(context: Context, permissions: Array<String>): Boolean =
    permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

@Preview(showBackground = true, backgroundColor = 0xFFFFFFFF, widthDp = 392, heightDp = 780)
@Composable
private fun BmsScreenPreview() {
    BMS_jreecoasys_forkTheme {
        BmsContent(
            state = BmsState(
                connected = true,
                status = "подключено",
                telemetry = BmsProtocol.Telemetry(
                    packMv = 14550,
                    cellsMv = listOf(2432, 2419, 2425, 2420, 2431, 2422),
                    cellMaxMv = 2432,
                    cellMinMv = 2419,
                    temp1C = 4.15,
                    temp2C = 1.65,
                ),
            ),
        )
    }
}
