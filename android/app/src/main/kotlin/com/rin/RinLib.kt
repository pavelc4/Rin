package com.rin

object RinLib {
    init {
        System.loadLibrary("rin")
    }

    external fun createEngine(width: Int, height: Int, fontSize: Float, homeDir: String, username: String, hasStoragePermission: Int, prefix: String, shellPath: String): Long
    external fun createRootEngine(width: Int, height: Int, fontSize: Float, homeDir: String, username: String, hasStoragePermission: Int, suPath: String, prefix: String, shellPath: String): Long
    external fun destroyEngine(handle: Long)
    external fun write(handle: Long, data: ByteArray): Int
    external fun writeToEngine(handle: Long, data: ByteArray): Int
    external fun render(handle: Long): Int
    external fun resize(handle: Long, width: Int, height: Int): Int
    external fun getLine(handle: Long, y: Int): String
    external fun getCursorX(handle: Long): Int
    external fun getCursorY(handle: Long): Int
    external fun getCellData(handle: Long, y: Int): String
    external fun getCellDataOptimized(handle: Long, y: Int): IntArray
    external fun hasDirtyRows(handle: Long): Boolean
    external fun isRowDirty(handle: Long, y: Int): Boolean
    external fun markAllDirty(handle: Long)
    external fun clearDirty(handle: Long)
    external fun isAlive(handle: Long): Boolean
    external fun hasApplicationCursorKeys(handle: Long): Boolean
    external fun isBracketedPaste(handle: Long): Boolean
    external fun isCursorVisible(handle: Long): Boolean
    external fun getScrollOffset(handle: Long): Int
    external fun scrollBy(handle: Long, delta: Int): Int
}
