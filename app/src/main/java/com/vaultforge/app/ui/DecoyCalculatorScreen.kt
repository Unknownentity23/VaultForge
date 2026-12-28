package com.vaultforge.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DecoyCalculatorScreen(
    secretPin: String,
    onUnlock: () -> Unit
) {
    var display by remember { mutableStateOf("0") }
    var firstOperand by remember { mutableStateOf<Double?>(null) }
    var pendingOp by remember { mutableStateOf<String?>(null) }
    var resetNext by remember { mutableStateOf(false) }

    fun pressDigit(d: String) {
        if (resetNext || display == "0") {
            display = if (d == ".") "0." else d
            resetNext = false
        } else if (d != "." || !display.contains(".")) {
            display += d
        }
    }

    fun pressOp(op: String) {
        firstOperand = display.toDoubleOrNull()
        pendingOp = op
        resetNext = true
    }

    fun pressEquals() {
        if (display == secretPin) {
            onUnlock()
            return
        }
        val a = firstOperand ?: return
        val b = display.toDoubleOrNull() ?: return
        val result = when (pendingOp) {
            "+" -> a + b
            "-" -> a - b
            "×" -> a * b
            "÷" -> if (b != 0.0) a / b else Double.NaN
            else -> b
        }
        display = if (result.isNaN()) {
            "Error"
        } else if (result % 1.0 == 0.0) {
            result.toLong().toString()
        } else {
            String.format("%.4f", result).trimEnd('0').trimEnd('.')
        }
        firstOperand = null
        pendingOp = null
        resetNext = true
    }

    val rows = listOf(
        listOf("C", "⌫", "%", "÷"),
        listOf("7", "8", "9", "×"),
        listOf("4", "5", "6", "-"),
        listOf("1", "2", "3", "+"),
        listOf("0", ".", "=")
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E0F12))
            .systemBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.Bottom
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.BottomEnd
        ) {
            Column(horizontalAlignment = Alignment.End) {
                if (pendingOp != null && firstOperand != null) {
                    Text(
                        text = "${firstOperand?.toString()?.removeSuffix(".0")} $pendingOp",
                        color = Color.Gray,
                        fontSize = 20.sp
                    )
                }
                Text(
                    text = display,
                    color = Color.White,
                    fontSize = 56.sp,
                    fontWeight = FontWeight.Light,
                    maxLines = 1,
                    textAlign = TextAlign.End
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        rows.forEach { row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                row.forEach { label ->
                    val weight = if (label == "0") 2f else 1f
                    val bgColor = when (label) {
                        "=", "+", "-", "×", "÷" -> Color(0xFFFF9F0A)
                        "C", "⌫", "%" -> Color(0xFF3A3C42)
                        else -> Color(0xFF1F2127)
                    }
                    Button(
                        onClick = {
                            when (label) {
                                "C" -> {
                                    display = "0"
                                    firstOperand = null
                                    pendingOp = null
                                    resetNext = false
                                }
                                "⌫" -> {
                                    display = if (display.length <= 1) "0" else display.dropLast(1)
                                }
                                "%" -> {
                                    val v = display.toDoubleOrNull() ?: 0.0
                                    display = (v / 100.0).toString()
                                }
                                "+", "-", "×", "÷" -> pressOp(label)
                                "=" -> pressEquals()
                                else -> pressDigit(label)
                            }
                        },
                        modifier = Modifier
                            .weight(weight)
                            .height(72.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = bgColor)
                    ) {
                        Text(label, fontSize = 26.sp, color = Color.White, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}
