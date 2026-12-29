package io.github.yingdu.appcore

import android.content.Context
import android.view.View
import io.github.yingdu.DisplayPage
import io.github.yingdu.api.GlassesApp
import io.github.yingdu.api.GlassesSession

/** 主屏 Braun 符号卡带与系统设置列表共用的图标枚举。 */
enum class SymbolIcon {
    HELLO,
    TEST_PATTERN,
    CHECKLIST,
    PROMPTER,
    BOARD,
    TRANSLATE,
}

/** 手机端 452×170 HUD 实时镜像内容模型。 */
sealed interface HudPreview {
    data object Idle : HudPreview

    data class Text(
        val title: String,
        val body: String,
        val status: String? = null,
        val page: DisplayPage = DisplayPage.PROMPTER,
    ) : HudPreview

    data class Image2bpp(
        val title: String,
        val packed2bpp: ByteArray,
        val footer: String = "452×170",
    ) : HudPreview {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Image2bpp) return false
            return title == other.title &&
                footer == other.footer &&
                packed2bpp.contentEquals(other.packed2bpp)
        }

        override fun hashCode(): Int {
            var result = title.hashCode()
            result = 31 * result + packed2bpp.contentHashCode()
            result = 31 * result + footer.hashCode()
            return result
        }
    }
}

/**
 * 双入口插件化眼镜应用描述接口。
 * 注册到 [AppRegistry] 后，自动生成主屏符号卡带；若声明 [hasConfigScreen] 并实现
 * [createConfigScreen]，自动出现在「系统设置 › 应用设置」列表。
 */
interface AppModule {
    val id: String
    val slotLabel: String
    val shortTitle: String
    val glyphHint: String
    val icon: SymbolIcon
    val requiresMic: Boolean get() = false
    val hasConfigScreen: Boolean get() = false

    fun createGlassesApp(
        session: GlassesSession,
        mirror: (HudPreview) -> Unit,
        onResult: (Result<Unit>) -> Unit,
    ): GlassesApp

    /** 非空时在「系统设置 › 应用设置」点击后展示对应独立配置子页（无 HUD）。 */
    fun createConfigScreen(
        context: Context,
        session: GlassesSession,
        onBack: () -> Unit,
    ): View? = null
}
