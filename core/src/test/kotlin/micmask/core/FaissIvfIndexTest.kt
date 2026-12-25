package micmask.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FaissIvfIndexTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun sparseListSortsPairsAndLeavesPaddingLast() {
        val index = indexOf(3f, -1f, 1f, 2f)
        val result = index.search(floatArrayOf(0f), 6)
        assertArrayEquals(intArrayOf(1, 2, 3, 0, -1, -1), result.indices)
        assertArrayEquals(floatArrayOf(1f, 1f, 4f, 9f, Float.MAX_VALUE, Float.MAX_VALUE), result.distances, 0f)
    }

    private fun indexOf(vararg values: Float): FaissIvfIndex {
        val bytes = ByteBuffer.allocate(32 + 8 * values.size).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("ATRIIDX1".toByteArray()).putInt(1).putInt(1).putInt(values.size)
        bytes.putInt(0).putInt(values.size).putFloat(0f)
        values.indices.forEach { bytes.putInt(it) }
        values.forEach { bytes.putFloat(it) }
        val file = File(temp.root, "sparse.atriidx")
        file.writeBytes(bytes.array())
        return FaissIvfIndex.load(file, 1)
    }
}
