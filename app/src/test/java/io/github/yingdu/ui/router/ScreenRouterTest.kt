package io.github.yingdu.ui.router

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRouterTest {

    private class FakeView(val route: ScreenRoute, val instanceId: Int) {
        var attached = false
        var visible = false
    }

    @Test
    fun startsAtHomeAndRefusesPoppingRoot() {
        val harness = RouterHarness()
        assertEquals(ScreenRoute.Home, harness.router.current)
        assertEquals(1, harness.router.depth)
        assertFalse(harness.router.canGoBack)
        assertEquals(listOf(ScreenRoute.Home), harness.router.entries)

        val homeView = harness.lastViewFor(ScreenRoute.Home)
        assertTrue(homeView.attached)
        assertTrue(homeView.visible)

        assertFalse(harness.router.pop())
        assertFalse(harness.router.popToRoot())
        assertEquals(ScreenRoute.Home, harness.router.current)
        assertTrue(harness.backChanges.isEmpty())
        assertTrue(harness.routeTransitions.isEmpty())
    }

    @Test
    fun pushesSubPagesWithoutDetachingHomeAndRestoresVisibilityOnPop() {
        val harness = RouterHarness()
        val homeView = harness.lastViewFor(ScreenRoute.Home)

        assertTrue(harness.router.push(ScreenRoute.Settings))
        assertEquals(ScreenRoute.Settings, harness.router.current)
        assertEquals(2, harness.router.depth)
        assertTrue(harness.router.canGoBack)
        assertEquals(listOf(true), harness.backChanges)
        assertTrue(homeView.attached)
        assertFalse(homeView.visible)
        assertTrue(harness.lastViewFor(ScreenRoute.Settings).visible)

        // 重复压入当前页为无操作
        assertFalse(harness.router.push(ScreenRoute.Settings))
        assertEquals(2, harness.router.depth)

        // 继续深入到视场位置子页：Home 与 Settings 均保留宿主中，绝不触发 Activity 销毁/离栈
        assertTrue(harness.router.push(ScreenRoute.OpticsPosition))
        assertEquals(ScreenRoute.OpticsPosition, harness.router.current)
        assertEquals(3, harness.router.depth)
        assertEquals(listOf(true), harness.backChanges)
        assertTrue(homeView.attached)
        assertFalse(homeView.visible)
        assertFalse(harness.lastViewFor(ScreenRoute.Settings).visible)
        assertTrue(harness.lastViewFor(ScreenRoute.OpticsPosition).visible)

        // 逐层返回
        assertTrue(harness.router.pop())
        assertEquals(ScreenRoute.Settings, harness.router.current)
        assertTrue(harness.router.canGoBack)
        assertTrue(harness.lastViewFor(ScreenRoute.Settings).visible)
        assertFalse(harness.lastViewFor(ScreenRoute.OpticsPosition).visible)
        assertTrue(harness.lastViewFor(ScreenRoute.OpticsPosition).attached)

        assertTrue(harness.router.pop())
        assertEquals(ScreenRoute.Home, harness.router.current)
        assertFalse(harness.router.canGoBack)
        assertEquals(listOf(true, false), harness.backChanges)
        assertTrue(homeView.visible)
        assertFalse(harness.router.pop())
    }

    @Test
    fun detachesAppConfigOnPopRecreatesFreshAndGuardsNullFactory() {
        val harness = RouterHarness(rejectModuleIds = setOf("missing"))
        assertTrue(harness.router.push(ScreenRoute.Settings))

        // 工厂返回 null 时不得破坏现有路由栈
        assertFalse(harness.router.push(ScreenRoute.AppConfig("missing")))
        assertEquals(ScreenRoute.Settings, harness.router.current)
        assertEquals(2, harness.router.depth)

        // 打开合法应用配置子页
        val cfgRoute = ScreenRoute.AppConfig("checklist")
        assertTrue(harness.router.push(cfgRoute))
        val firstCfgView = harness.lastViewFor(cfgRoute)
        assertTrue(firstCfgView.attached)
        assertTrue(firstCfgView.visible)

        // 出栈后立即解绑销毁，再次进入创建全新实例以读取最新配置
        assertTrue(harness.router.pop())
        assertFalse(firstCfgView.attached)
        assertFalse(firstCfgView.visible)
        assertEquals(ScreenRoute.Settings, harness.router.current)

        assertTrue(harness.router.push(cfgRoute))
        val secondCfgView = harness.lastViewFor(cfgRoute)
        assertTrue(secondCfgView.instanceId != firstCfgView.instanceId)
        assertTrue(secondCfgView.attached)
        assertTrue(secondCfgView.visible)

        // popToRoot 一次性回退到 Home 并销毁 AppConfig
        assertTrue(harness.router.popToRoot())
        assertEquals(ScreenRoute.Home, harness.router.current)
        assertFalse(harness.router.canGoBack)
        assertFalse(secondCfgView.attached)
        assertTrue(harness.lastViewFor(ScreenRoute.Home).visible)
    }

    @Test
    fun pushingAncestorRouteUnwindsInsteadOfCreatingCycle() {
        val harness = RouterHarness()
        assertTrue(harness.router.push(ScreenRoute.Settings))
        assertTrue(harness.router.push(ScreenRoute.EventLogs))
        assertEquals(
            listOf(ScreenRoute.Home, ScreenRoute.Settings, ScreenRoute.EventLogs),
            harness.router.entries,
        )

        // 从日志页再次 push Settings 自动回退至 Settings
        assertTrue(harness.router.push(ScreenRoute.Settings))
        assertEquals(listOf(ScreenRoute.Home, ScreenRoute.Settings), harness.router.entries)
        assertTrue(harness.lastViewFor(ScreenRoute.Settings).visible)
        assertFalse(harness.lastViewFor(ScreenRoute.EventLogs).visible)

        // push Home 自动回退到根页面
        assertTrue(harness.router.push(ScreenRoute.Home))
        assertEquals(listOf(ScreenRoute.Home), harness.router.entries)
        assertFalse(harness.router.canGoBack)
        assertTrue(harness.lastViewFor(ScreenRoute.Home).visible)
    }

    private class RouterHarness(
        private val rejectModuleIds: Set<String> = emptySet(),
    ) {
        private var nextId = 1
        private val created = linkedMapOf<ScreenRoute, FakeView>()
        val backChanges = mutableListOf<Boolean>()
        val routeTransitions = mutableListOf<Pair<ScreenRoute?, ScreenRoute>>()

        val router = ScreenRouterCore<FakeView>(
            createView = { route ->
                if (route is ScreenRoute.AppConfig && route.moduleId in rejectModuleIds) {
                    null
                } else {
                    FakeView(route, nextId++).also { created[route] = it }
                }
            },
            attachView = { it.attached = true },
            detachView = { it.attached = false },
            setVisible = { view, visible -> view.visible = visible },
            onRouteChanged = { current, prev -> routeTransitions.add(prev to current) },
            onCanGoBackChanged = { backChanges.add(it) },
        )

        fun lastViewFor(route: ScreenRoute): FakeView =
            requireNotNull(created[route]) { "未创建路由视图: $route" }
    }
}
