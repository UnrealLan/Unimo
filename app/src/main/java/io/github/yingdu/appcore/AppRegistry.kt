package io.github.yingdu.appcore

/**
 * 插件化应用与独立配置页注册表。
 * 保持注册顺序，强制模块 id 唯一，供主屏卡带网格与「系统设置 › 应用设置」共同驱动。
 */
class AppRegistry(initialModules: List<AppModule> = emptyList()) {
    private val ordered = mutableListOf<AppModule>()
    private val byId = linkedMapOf<String, AppModule>()

    init {
        for (module in initialModules) {
            register(module)
        }
    }

    val modules: List<AppModule> get() = ordered.toList()

    fun register(module: AppModule): AppRegistry {
        require(module.id.isNotBlank()) { "AppModule.id 不能为空" }
        require(module.id !in byId) { "重复注册 AppModule: ${module.id}" }
        byId[module.id] = module
        ordered.add(module)
        return this
    }

    fun findById(id: String): AppModule? = byId[id]

    /** 返回声明拥有独立配置页的模块列表，保持注册顺序。 */
    fun configurableModules(): List<AppModule> = ordered.filter { it.hasConfigScreen }
}
