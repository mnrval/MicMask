package com.taocrypt.micmask.ui2

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.taocrypt.micmask.repo.ResourcePage
import com.taocrypt.micmask.tr

/**
 * test13：「从文件导入场景预设」「导入机架」「导入皮肤」的文件选择器什么都没选就返回时，问一句「没有想导入的 xx？」，
 * 按钮跳到官网资源页「虚拟声卡」类目（[ResourcePage.VSC]）。[state] 的值 = 要显示的类别名（已翻译），null = 不显示。
 * test14：改用与其他页面相同的 [NoPickDialog]（官网资源页 / 腾讯频道 / 取消三个整行按钮），风格统一。
 */
@Composable
internal fun rememberImportMiss(): MutableState<String?> = remember { mutableStateOf(null) }

@Composable
internal fun ImportMissDialog(state: MutableState<String?>) {
    val what = state.value ?: return
    NoPickDialog(tr("没有想导入的{0}？", what), ResourcePage.VSC) { state.value = null }
}
