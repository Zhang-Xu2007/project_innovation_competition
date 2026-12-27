package com.swc.memoryanchor.feature

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.swc.memoryanchor.contract.CoordinateSystem

/**
 * §5.3/§6.2 地图渲染槽位：业务层仅输出标准坐标轨迹点，具体地图 SDK 实现可替换。
 * 实现方必须显式声明 targetCrs（国内高德/百度实现需在适配层转 GCJ-02 并缓存）。
 */
interface MapRendererSlot {
    val targetCrs: CoordinateSystem

    @Composable
    fun Render(
        stops: List<TrailStopUi>,
        selectedStopId: String?,
        onSelectStop: (String) -> Unit,
        modifier: Modifier
    )
}
