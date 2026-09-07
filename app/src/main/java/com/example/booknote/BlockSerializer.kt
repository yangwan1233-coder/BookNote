package com.example.booknote

import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID

// 专门用于存盘的中间件模型，完美避开 Compose 状态类的序列化崩溃
data class BlockSaveModel(
    val type: String, // 类型标识："text", "table", "mindmap"
    val textContent: String = "",
    val title: String = "",
    val tableData: TableData? = null,
    val mindMapRoot: MindMapNode? = null,
    // 🌟【新增】：把 block.id 一起存盘。
    // 不存这个字段的后果：撤销/重做用 serializeBlocks -> deserializeBlocks
    // 做深拷贝时，每次都会把所有 Block 的 id 重新随机一遍。key(block.id)
    // 一旦发现 id 变了，就会认为这是全新的 Block，把整个输入框子树连带
    // 光标、焦点状态一起销毁重建——按一次撤销，所有正在编辑的 Block 全部重置。
    val id: String = ""
)

object BlockSerializer {
    private val gson = Gson()

    // 1. 将界面上的 blocks 打包成 String 存盘
    fun serializeBlocks(blocks: List<UIBlock>): String {
        val saveList = blocks.map { block ->
            when (block) {
                is UITextBlock -> BlockSaveModel(type = "text", textContent = block.content.text, id = block.id)
                is UITableBlock -> BlockSaveModel(type = "table", tableData = block.tableData, id = block.id)
                is UIMindMapBlock -> BlockSaveModel(
                    type = "mindmap",
                    // 💡 【核心修复 1】：打包存盘时，必须把 block.title 塞进模型里！绝不能把它落下！
                    title = block.title,
                    mindMapRoot = block.rootNode,
                    id = block.id
                )
            }
        }
        return gson.toJson(saveList)
    }

    // 2. 从数据库读取 String 恢复为界面上的 blocks
    fun deserializeBlocks(json: String): SnapshotStateList<UIBlock> {
        if (json.isBlank()) return mutableListOf<UIBlock>().toMutableStateList()

        return try {
            val type = object : TypeToken<List<BlockSaveModel>>() {}.type
            val saveList: List<BlockSaveModel> = gson.fromJson(json, type)

            saveList.mapNotNull { model ->
                // 🛡️ Gson 反序列化 Kotlin data class 时不会走构造函数、不会套用默认值，
                // 旧数据（还没有 id 字段时存下的）读出来 model.id 实际是 null，
                // 哪怕类型签名写的是非空 String —— 这里必须再兜底一次，否则
                // 老笔记打开后所有 Block 的 id 都是同一个空字符串，key() 直接冲突。
                val resolvedId = model.id?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                when (model.type) {
                    // 🛡️ 【大厂防崩溃优化】：加上 ?: "" 兜底，防止读取旧数据时因 null 导致整个列表白屏崩溃
                    "text" -> UITextBlock(
                        content = androidx.compose.ui.text.input.TextFieldValue(model.textContent ?: ""),
                        id = resolvedId
                    )
                    "table" -> model.tableData?.let { UITableBlock(tableData = it, id = resolvedId) }
                    "mindmap" -> model.mindMapRoot?.let {
                        UIMindMapBlock(
                            id = resolvedId,
                            // 🛡️ 【核心修复 2】：读取时同样加上 ?: "" 防御性校验
                            title = model.title ?: "",
                            rootNode = it
                        )
                    }

                    else -> null
                }
            }.toMutableStateList()
        } catch (e: Exception) {
            e.printStackTrace()
            mutableListOf<UIBlock>().toMutableStateList()
        }
    }
}