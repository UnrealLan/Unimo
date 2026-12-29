package io.github.yingdu.ui.router

import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout

/**
 * 单 Activity 内置路由定义：
 * 所有主屏、系统设置及子页均在单一 Activity 内切换，绝不触发 `MainActivity.onStop()`/`detach()`，
 * 保障眼镜端投屏画面（如校准用 `02 测试图`）在切入「视场位置」等设置子页时持续在线。
 */
sealed interface ScreenRoute {
    data object Home : ScreenRoute
    data object Settings : ScreenRoute
    data object OpticsPosition : ScreenRoute
    data class AppConfig(val moduleId: String) : ScreenRoute
    data object AboutGlasses : ScreenRoute
    data object EventLogs : ScreenRoute
}

/**
 * 纯 Kotlin 路由栈与视图生命周期核心（无 Android 依赖，支持 JVM 单元测试）：
 * - 根页面固定为 [ScreenRoute.Home]，不可弹出；
 * - 重复 push 当前页为无操作，避免误触产生重复栈帧；
 * - push 已存在于栈中的页面自动回退至该层，避免循环入栈；
 * - 静态页面默认保留实例以维持输入与滚动状态，动态 [ScreenRoute.AppConfig] 出栈即销毁释放。
 */
class ScreenRouterCore<V : Any>(
    private val createView: (ScreenRoute) -> V?,
    private val attachView: (V) -> Unit,
    private val detachView: (V) -> Unit,
    private val setVisible: (V, Boolean) -> Unit,
    private val shouldRetain: (ScreenRoute) -> Boolean = { it !is ScreenRoute.AppConfig },
    private val onRouteChanged: (current: ScreenRoute, previous: ScreenRoute?) -> Unit = { _, _ -> },
    private val onCanGoBackChanged: (Boolean) -> Unit = {},
) {
    private val stack = ArrayDeque<ScreenRoute>()
    private val mounted = linkedMapOf<ScreenRoute, V>()

    val current: ScreenRoute get() = stack.last()
    val depth: Int get() = stack.size
    val canGoBack: Boolean get() = stack.size > 1
    val entries: List<ScreenRoute> get() = stack.toList()

    init {
        val homeView = requireNotNull(createView(ScreenRoute.Home)) {
            "ScreenRoute.Home 视图工厂不能返回 null"
        }
        mounted[ScreenRoute.Home] = homeView
        attachView(homeView)
        setVisible(homeView, true)
        stack.addLast(ScreenRoute.Home)
    }

    /**
     * 压入目标页面。
     * 若目标已是当前页返回 `false`；若目标已在历史栈中则自动退回该层；
     * 若工厂返回 `null`（例如配置模块不存在或服务未就绪）则保持原栈不变并返回 `false`。
     */
    fun push(route: ScreenRoute): Boolean {
        val prev = current
        if (route == prev) return false

        val existingIndex = stack.indexOf(route)
        if (existingIndex >= 0) {
            return popUntilIndex(existingIndex)
        }

        val wasCanGoBack = canGoBack
        val nextView = mounted[route] ?: run {
            val created = createView(route) ?: return false
            mounted[route] = created
            attachView(created)
            created
        }

        mounted[prev]?.let { setVisible(it, false) }
        setVisible(nextView, true)
        stack.addLast(route)

        notifyBackCapabilityIfChanged(wasCanGoBack)
        onRouteChanged(route, prev)
        return true
    }

    /** 弹出栈顶页面并返回上一层；位于根页面 [ScreenRoute.Home] 时返回 `false`。 */
    fun pop(): Boolean {
        if (stack.size <= 1) return false
        return popUntilIndex(stack.lastIndex - 1)
    }

    /** 一步回到根页面 [ScreenRoute.Home]。 */
    fun popToRoot(): Boolean {
        if (stack.size <= 1) return false
        return popUntilIndex(0)
    }

    private fun popUntilIndex(targetIndex: Int): Boolean {
        if (targetIndex < 0 || targetIndex >= stack.lastIndex) return false
        val prev = current
        val wasCanGoBack = canGoBack

        while (stack.lastIndex > targetIndex) {
            val removed = stack.removeLast()
            val removedView = mounted[removed]
            if (removedView != null) {
                setVisible(removedView, false)
                if (!shouldRetain(removed)) {
                    detachView(removedView)
                    mounted.remove(removed)
                }
            }
        }

        val now = current
        mounted[now]?.let { setVisible(it, true) }
        notifyBackCapabilityIfChanged(wasCanGoBack)
        onRouteChanged(now, prev)
        return true
    }

    private fun notifyBackCapabilityIfChanged(previousCanGoBack: Boolean) {
        val nowCanGoBack = canGoBack
        if (nowCanGoBack != previousCanGoBack) {
            onCanGoBackChanged(nowCanGoBack)
        }
    }
}

/** Android `FrameLayout` 宿主适配器，封装 [ScreenRouterCore] 管理同 Activity 多页面切换。 */
class ScreenRouter(
    private val container: FrameLayout,
    viewFactory: (ScreenRoute) -> View?,
    onRouteChanged: (current: ScreenRoute, previous: ScreenRoute?) -> Unit = { _, _ -> },
    onCanGoBackChanged: (Boolean) -> Unit = {},
) {
    private val core = ScreenRouterCore<View>(
        createView = viewFactory,
        attachView = { view ->
            if (view.parent == null) {
                container.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
        },
        detachView = { view ->
            container.removeView(view)
        },
        setVisible = { view, visible ->
            view.visibility = if (visible) View.VISIBLE else View.GONE
        },
        onRouteChanged = onRouteChanged,
        onCanGoBackChanged = onCanGoBackChanged,
    )

    val current: ScreenRoute get() = core.current
    val depth: Int get() = core.depth
    val canGoBack: Boolean get() = core.canGoBack
    val entries: List<ScreenRoute> get() = core.entries

    fun push(route: ScreenRoute): Boolean = core.push(route)
    fun pop(): Boolean = core.pop()
    fun popToRoot(): Boolean = core.popToRoot()
}
