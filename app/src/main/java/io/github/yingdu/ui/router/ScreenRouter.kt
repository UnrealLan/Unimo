package io.github.yingdu.ui.router

import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import io.github.yingdu.ui.theme.IndustrialTheme.dpF
import io.github.yingdu.ui.theme.TactileMotion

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

    /** 返回当前已挂载的视图实例（供宿主适配器执行丝滑转场动画）。 */
    fun viewFor(route: ScreenRoute): V? = mounted[route]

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

/**
 * Android `FrameLayout` 宿主适配器：
 * 封装 [ScreenRouterCore] 并提供可中断、硬件加速的水平视差推入/弹出转场，
 * 让单 Activity 页面切换丝滑顺手且绝不触发 `onStop()`/`detach()`。
 */
class ScreenRouter(
    private val container: FrameLayout,
    viewFactory: (ScreenRoute) -> View?,
    onRouteChanged: (current: ScreenRoute, previous: ScreenRoute?) -> Unit = { _, _ -> },
    onCanGoBackChanged: (Boolean) -> Unit = {},
) {
    private var activeTransitionToken = 0
    private var deferredLeavingView: View? = null
    private var deferredDetach = false
    private val pendingDetaches = mutableSetOf<View>()

    private val core: ScreenRouterCore<View>

    init {
        core = ScreenRouterCore(
            createView = viewFactory,
            attachView = { view ->
                pendingDetaches.remove(view)
                view.animate().cancel()
                view.translationX = 0f
                view.alpha = 1f
                if (view.parent == null) {
                    container.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                }
            },
            detachView = { view ->
                if (view === deferredLeavingView) {
                    deferredDetach = true
                    pendingDetaches.add(view)
                } else {
                    view.animate().cancel()
                    container.removeView(view)
                }
            },
            setVisible = { view, visible ->
                if (visible) {
                    view.visibility = View.VISIBLE
                } else if (view !== deferredLeavingView) {
                    view.animate().cancel()
                    view.translationX = 0f
                    view.alpha = 1f
                    view.visibility = View.GONE
                }
            },
            onRouteChanged = onRouteChanged,
            onCanGoBackChanged = onCanGoBackChanged,
        )
    }

    val current: ScreenRoute get() = core.current
    val depth: Int get() = core.depth
    val canGoBack: Boolean get() = core.canGoBack
    val entries: List<ScreenRoute> get() = core.entries

    fun push(route: ScreenRoute): Boolean {
        val prevRoute = core.current
        val prevDepth = core.depth
        val prevView = core.viewFor(prevRoute)
        val isPoppingAncestor = core.entries.contains(route) && route != prevRoute

        return runWithTransition(
            prevView = prevView,
            isPop = isPoppingAncestor || prevDepth > core.depth,
            operation = { core.push(route) },
        )
    }

    fun pop(): Boolean {
        val prevView = core.viewFor(core.current)
        return runWithTransition(
            prevView = prevView,
            isPop = true,
            operation = { core.pop() },
        )
    }

    fun popToRoot(): Boolean {
        val prevView = core.viewFor(core.current)
        return runWithTransition(
            prevView = prevView,
            isPop = true,
            operation = { core.popToRoot() },
        )
    }

    private fun runWithTransition(
        prevView: View?,
        isPop: Boolean,
        operation: () -> Boolean,
    ): Boolean {
        val animate = TactileMotion.animationsEnabled() && prevView != null
        deferredLeavingView = if (animate) prevView else null
        deferredDetach = false

        val changed = operation()
        val leaving = deferredLeavingView
        val detachLeaving = deferredDetach
        deferredLeavingView = null
        deferredDetach = false

        if (!changed) {
            if (leaving != null) pendingDetaches.remove(leaving)
            return false
        }

        val entering = core.viewFor(core.current) ?: return true
        if (!animate || leaving == null || leaving === entering) {
            if (leaving != null && leaving !== entering) {
                finishLeaving(leaving, detachLeaving)
            }
            entering.animate().cancel()
            entering.translationX = 0f
            entering.alpha = 1f
            entering.visibility = View.VISIBLE
            return true
        }

        val token = ++activeTransitionToken
        val width = container.width.takeIf { it > 0 }?.toFloat() ?: dpF(container.context, 360f)
        val enterOffset = width * 0.20f
        val parallaxOffset = width * 0.08f
        val exitOffset = width * 0.24f

        // 清理除当前进出两页之外的残留旧视图，防止快速连点残留叠层
        flushStalePendingDetaches(keep = setOf(leaving, entering))

        leaving.animate().cancel()
        entering.animate().cancel()
        leaving.visibility = View.VISIBLE
        entering.visibility = View.VISIBLE

        if (!isPop) {
            entering.bringToFront()
            entering.translationX = enterOffset
            entering.alpha = 0f
            leaving.translationX = 0f
            leaving.alpha = 1f

            entering.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(TactileMotion.PAGE_PUSH_MS)
                .setInterpolator(TactileMotion.EASE_OUT_QUINT)
                .withLayer()
                .start()

            leaving.animate()
                .translationX(-parallaxOffset)
                .alpha(0.86f)
                .setDuration(TactileMotion.PAGE_PUSH_MS)
                .setInterpolator(TactileMotion.EASE_OUT_QUINT)
                .withLayer()
                .withEndAction {
                    if (core.viewFor(core.current) !== leaving) {
                        finishLeaving(leaving, detachLeaving || leaving in pendingDetaches)
                    } else if (token == activeTransitionToken) {
                        leaving.translationX = 0f
                        leaving.alpha = 1f
                    }
                }
                .start()
        } else {
            leaving.bringToFront()
            entering.translationX = -parallaxOffset
            entering.alpha = 0.88f
            leaving.translationX = 0f
            leaving.alpha = 1f

            entering.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(TactileMotion.PAGE_POP_MS)
                .setInterpolator(TactileMotion.EASE_OUT_QUINT)
                .withLayer()
                .start()

            leaving.animate()
                .translationX(exitOffset)
                .alpha(0f)
                .setDuration(TactileMotion.PAGE_POP_MS)
                .setInterpolator(TactileMotion.EASE_OUT_QUINT)
                .withLayer()
                .withEndAction {
                    if (core.viewFor(core.current) !== leaving) {
                        finishLeaving(leaving, detachLeaving || leaving in pendingDetaches)
                    } else if (token == activeTransitionToken) {
                        leaving.translationX = 0f
                        leaving.alpha = 1f
                    }
                }
                .start()
        }
        return true
    }

    private fun finishLeaving(view: View, shouldDetach: Boolean) {
        view.translationX = 0f
        view.alpha = 1f
        view.visibility = View.GONE
        if (shouldDetach || pendingDetaches.remove(view)) {
            pendingDetaches.remove(view)
            container.removeView(view)
        }
    }

    private fun flushStalePendingDetaches(keep: Set<View>) {
        val stale = pendingDetaches.filter { it !in keep }
        for (v in stale) {
            v.animate().cancel()
            pendingDetaches.remove(v)
            container.removeView(v)
        }
    }
}
