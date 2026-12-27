package com.swc.memoryanchor.feature

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.swc.memoryanchor.contract.CoordinateSystem
import com.swc.memoryanchor.contract.GeoPoint

/**
 * §6.2 v1 默认离线矢量足迹槽位：
 * - Compose Canvas 局部等距近似投影（x = Δlon·cos(centerLat)，y = -Δlat）；
 * - 投影结果 remember 缓存而非逐帧重算（归一化坐标，绘制时按画布等比缩放）；
 * - 超过 40 个点位启用近距聚合以控帧耗；
 * - 直线折线并显式标注「足迹示意，非实际路线」；
 * - 无坐标瞬间不进本槽位（由页面归入「未定位瞬间」折叠区）；
 * - 未知拍摄时间的点不参与连线（timeLabel 为空即不连）。
 *
 * 入库数据恒为 WGS-84，本槽位不做坐标系逆转换：离线示意投影在局部尺度下
 * 坐标系间平移不影响「示意」语义，targetCrs 如实声明 WGS84。
 */
object OfflineVectorTrailMapSlot : MapRendererSlot {

    override val targetCrs: CoordinateSystem = CoordinateSystem.WGS84

    /** 近距聚合阈值：超过 40 站时启用经纬度网格聚合。 */
    private const val CLUSTER_ENABLED_ABOVE = 40
    private const val CLUSTER_CELL_DEG = 0.01

    /** 归一化空间坐标（中心 0,0，最大半径 1），绘制时乘视口半宽。 */
    private data class ProjectedStop(
        val stop: TrailStopUi,
        val nx: Float,
        val ny: Float
    )

    @Composable
    override fun Render(
        stops: List<TrailStopUi>,
        selectedStopId: String?,
        onSelectStop: (String) -> Unit,
        modifier: Modifier
    ) {
        if (stops.isEmpty()) {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无可定位的足迹点", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return
        }

        // remember 缓存投影：仅当点位集合变化时重算（§6.2 不逐帧重算）
        val projected = remember(stops) { projectStops(stops) }
        var canvasSize by remember { mutableStateOf(IntSize.Zero) }

        val lineColor = MaterialTheme.colorScheme.primary
        val pointColor = MaterialTheme.colorScheme.primary
        val selectedColor = MaterialTheme.colorScheme.tertiary
        val labelBg = MaterialTheme.colorScheme.surfaceVariant

        fun toPx(p: ProjectedStop, w: Float, h: Float): Offset {
            val half = minOf(w, h) / 2f
            return Offset(w / 2f + p.nx * half * 0.92f, h / 2f + p.ny * half * 0.92f)
        }

        Box(modifier = modifier) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(projected, canvasSize) {
                        detectTapGestures { tap ->
                            val w = canvasSize.width.toFloat()
                            val h = canvasSize.height.toFloat()
                            if (w > 0 && h > 0) {
                                val hit = projected.minByOrNull {
                                    (toPx(it, w, h) - tap).getDistance()
                                }
                                if (hit != null && (toPx(hit, w, h) - tap).getDistance() < 96f) {
                                    onSelectStop(hit.stop.stopId)
                                }
                            }
                        }
                    }
            ) {
                val w = size.width
                val h = size.height
                // 连线：仅连接有拍摄时间的点，按站点序（sequenceNumber 升序已排序）
                val connectable = projected.filter { it.stop.timeLabel.isNotBlank() }
                for (i in 0 until connectable.size - 1) {
                    drawLine(
                        color = lineColor.copy(alpha = 0.55f),
                        start = toPx(connectable[i], w, h),
                        end = toPx(connectable[i + 1], w, h),
                        strokeWidth = 4f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 12f), 0f)
                    )
                }
                for (p in projected) {
                    val isSelected = p.stop.stopId == selectedStopId
                    val center = toPx(p, w, h)
                    drawCircle(
                        color = if (isSelected) selectedColor else pointColor,
                        radius = if (isSelected) 18f else 11f,
                        center = center
                    )
                    drawCircle(
                        color = Color.White,
                        radius = if (isSelected) 8f else 4.5f,
                        center = center
                    )
                }
                drawRect(
                    color = lineColor.copy(alpha = 0.15f),
                    style = Stroke(width = 2f),
                    size = Size(w - 2f, h - 2f),
                    topLeft = Offset(1f, 1f)
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(labelBg.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "足迹示意，非实际路线",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                stops.firstOrNull { it.stopId == selectedStopId }?.let { sel ->
                    Text(
                        text = "${sel.sequenceNumber + 1}·${sel.title} ${sel.timeLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (stops.size > CLUSTER_ENABLED_ABOVE) {
                Text(
                    text = "已聚合近距点位（原始 ${stops.size} 站）",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .background(labelBg.copy(alpha = 0.85f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }

    /** 等距近似投影到归一化平面（中心 0,0，半径 ≤1）；>40 点先经纬度网格聚合。 */
    private fun projectStops(stops: List<TrailStopUi>): List<ProjectedStop> {
        val clustered = if (stops.size > CLUSTER_ENABLED_ABOVE) {
            stops.groupBy {
                (it.pointInTargetCrs.latitude / CLUSTER_CELL_DEG).toInt() to
                    (it.pointInTargetCrs.longitude / CLUSTER_CELL_DEG).toInt()
            }.map { (_, group) ->
                val first = group.first()
                first.copy(
                    photoIds = group.flatMap { g -> g.photoIds },
                    pointInTargetCrs = GeoPoint(
                        group.map { g -> g.pointInTargetCrs.latitude }.average(),
                        group.map { g -> g.pointInTargetCrs.longitude }.average()
                    )
                )
            }
        } else stops

        val centerLat = clustered.map { it.pointInTargetCrs.latitude }.average()
        val centerLon = clustered.map { it.pointInTargetCrs.longitude }.average()
        val cosLat = kotlin.math.cos(Math.toRadians(centerLat))

        val raw = clustered.sortedBy { it.sequenceNumber }.map { stop ->
            val dx = ((stop.pointInTargetCrs.longitude - centerLon) * cosLat).toFloat()
            val dy = (-(stop.pointInTargetCrs.latitude - centerLat)).toFloat()
            stop to Offset(dx, dy)
        }
        val maxAbs = raw.maxOfOrNull { maxOf(kotlin.math.abs(it.second.x), kotlin.math.abs(it.second.y)) } ?: 0f
        val scale = if (maxAbs < 1e-9f) 1f else 1f / maxAbs
        return raw.map { (stop, pos) ->
            ProjectedStop(stop = stop, nx = pos.x * scale, ny = pos.y * scale)
        }
    }
}
