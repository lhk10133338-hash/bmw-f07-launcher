package com.hyteck.bmwf07launcher.mcu

/**
 * v5.22 (2026-12-07) — one DEX read as **classes, methods and fields**, not just strings.
 *
 * [DexStrings] answers "which names does this APK carry"; this answers "what methods does this
 * interface declare, in what order, with which parameter and return types, and what value does each
 * `TRANSACTION_` constant hold". The question the user asked of v5.22 is the second one: the unit's
 * `com.ts.tsspeechlib.car.ITsSpeechCar` was bound in 36 ms by v5.21, and a bound binder is worth
 * nothing until the methods behind it are known by name and number.
 *
 * The walk is the DEX format itself — header → `string_ids` → `type_ids` / `proto_ids` /
 * `field_ids` / `method_ids` → `class_defs` → `class_data_item` → `encoded_array` (the static
 * values, where an AIDL `Stub`'s `static final int TRANSACTION_x = FIRST_CALL_TRANSACTION + n` is
 * stored as the number it folded to). Every offset is bounds-checked, a damaged or unexpected DEX
 * ends the walk instead of throwing, and a class that fails to parse is skipped while the rest of
 * the file is still read — a vendor APK is 20 MB of code written for a head unit, not for a parser.
 *
 * Only the classes [wanted] accepts have their `class_data` decoded, so a 30,000-class APK costs
 * one pass over its class table and not 30,000 method tables.
 *
 * Kept free of Android so a real DEX can be parsed on the JVM (see `DexClassesTest`, which builds
 * its fixture with the SDK's own `aidl` and `d8`).
 */
internal object DexClasses {

    /** `class_def_item.access_flags` bit for an interface. */
    const val ACC_INTERFACE = 0x0200

    /** The DEX header's own size; no table can start before it. */
    private const val HEADER_SIZE = 0x70

    private const val STRING_IDS_SIZE = 0x38
    private const val STRING_IDS_OFF = 0x3C
    private const val TYPE_IDS_SIZE = 0x40
    private const val TYPE_IDS_OFF = 0x44
    private const val PROTO_IDS_SIZE = 0x48
    private const val PROTO_IDS_OFF = 0x4C
    private const val FIELD_IDS_SIZE = 0x50
    private const val FIELD_IDS_OFF = 0x54
    private const val METHOD_IDS_SIZE = 0x58
    private const val METHOD_IDS_OFF = 0x5C
    private const val CLASS_DEFS_SIZE = 0x60
    private const val CLASS_DEFS_OFF = 0x64

    /** `class_def_item` is 32 bytes; `class_data_off` and `static_values_off` are the last two. */
    private const val CLASS_DEF_SIZE = 32
    private const val CLASS_DATA_OFF = 24
    private const val STATIC_VALUES_OFF = 28

    /** `no_index` — the value of an absent superclass or interface table offset. */
    private const val NO_INDEX = -1

    /** No interface of this unit takes more than a handful of parameters. */
    private const val MAX_PARAMS = 32

    /** A class_data_item with more members than this is not one this probe has to read. */
    private const val MAX_MEMBERS = 4096

    /** A static array longer than this is a table, not the constant list being looked for. */
    private const val MAX_VALUES = 512

    /** One method as the DEX declares it. */
    data class Method(
        val name: String,
        val ret: String,
        val params: List<String> = emptyList(),
        val accessFlags: Int = 0
    )

    /** One field, with its static value when the DEX carries one (`TRANSACTION_x` = 1, 2, …). */
    data class Field(
        val name: String,
        val type: String,
        val value: Int? = null
    )

    /** One class: its own name, what it extends, and the members the DEX lists for it. */
    data class Found(
        val name: String,
        val accessFlags: Int = 0,
        val superName: String? = null,
        val interfaces: List<String> = emptyList(),
        val methods: List<Method> = emptyList(),
        val fields: List<Field> = emptyList()
    ) {
        val isInterface: Boolean get() = accessFlags and ACC_INTERFACE != 0
    }

    /**
     * Every class of [bytes] whose name [wanted] accepts, in the DEX's own order. An empty list is
     * either "no such class" or "this file cannot be walked"; [DexStrings.readable] tells which
     * before the call, which is how the probe writes `읽지 못함` instead of `0개`.
     */
    fun classes(bytes: ByteArray, wanted: (String) -> Boolean): List<Found> {
        if (bytes.size < HEADER_SIZE) return emptyList()
        return try {
            val dex = Dex(bytes)
            dex.read(wanted)
        } catch (error: Throwable) {
            emptyList()
        }
    }

    /** The class names [bytes] carries, without decoding any of their members. */
    fun names(bytes: ByteArray): List<String> = classes(bytes) { true }.map { it.name }

    /** A DEX descriptor as a type name: `I` → `int`, `Ljava/lang/String;` → `java.lang.String`. */
    fun typeName(descriptor: String): String = when (descriptor) {
        "V" -> "void"
        "Z" -> "boolean"
        "B" -> "byte"
        "S" -> "short"
        "C" -> "char"
        "I" -> "int"
        "J" -> "long"
        "F" -> "float"
        "D" -> "double"
        else -> when {
            descriptor.startsWith("L") && descriptor.endsWith(";") ->
                descriptor.substring(1, descriptor.length - 1).replace('/', '.')
            descriptor.startsWith("[") -> typeName(descriptor.substring(1)) + "[]"
            else -> descriptor
        }
    }

    /** The short form of a type name: `java.lang.String` → `String`, `int` → `int`. */
    fun shortType(type: String): String = if (type.endsWith("[]")) {
        shortType(type.dropLast(2)) + "[]"
    } else {
        type.substringAfterLast('.')
    }

    /** Thrown inside the walk and caught at the top of it; never escapes [classes]. */
    private class Damaged : RuntimeException()

    /** A bounds-checked cursor over one DEX, read little-endian. */
    private class Dex(private val bytes: ByteArray) {

        private val strings = HashMap<Int, String>()
        private val stringCount = u4(STRING_IDS_SIZE)
        private val stringIdsOff = u4(STRING_IDS_OFF)
        private val typeCount = u4(TYPE_IDS_SIZE)
        private val typeIdsOff = u4(TYPE_IDS_OFF)
        private val protoCount = u4(PROTO_IDS_SIZE)
        private val protoIdsOff = u4(PROTO_IDS_OFF)
        private val fieldCount = u4(FIELD_IDS_SIZE)
        private val fieldIdsOff = u4(FIELD_IDS_OFF)
        private val methodCount = u4(METHOD_IDS_SIZE)
        private val methodIdsOff = u4(METHOD_IDS_OFF)

        fun read(wanted: (String) -> Boolean): List<Found> {
            val count = u4(CLASS_DEFS_SIZE)
            val off = u4(CLASS_DEFS_OFF)
            if (count <= 0 || off < HEADER_SIZE) return emptyList()
            if (off.toLong() + count.toLong() * CLASS_DEF_SIZE > bytes.size.toLong()) {
                // A table that runs past the file is a damaged DEX, not a short one.
                return emptyList()
            }
            val out = ArrayList<Found>()
            for (index in 0 until count) {
                val base = off + index * CLASS_DEF_SIZE
                val name = type(u4(base)) ?: continue
                if (!wanted(name)) continue
                // One unreadable class must not cost the others their lines.
                val found = try {
                    readClass(name, base)
                } catch (error: Damaged) {
                    Found(name, u4(base + 4))
                }
                out.add(found)
            }
            return out
        }

        private fun readClass(name: String, base: Int): Found {
            val access = u4(base + 4)
            val superIndex = u4(base + 8)
            val interfacesOff = u4(base + 12)
            val classDataOff = u4(base + CLASS_DATA_OFF)
            val staticValuesOff = u4(base + STATIC_VALUES_OFF)
            val superName = if (superIndex == NO_INDEX) null else type(superIndex)
            val interfaces = typeList(interfacesOff)
            val (methods, fields) = classData(classDataOff, staticValuesOff)
            return Found(name, access, superName, interfaces, methods, fields)
        }

        /**
         * `class_data_item`: four uleb128 counts, then the diff-encoded static fields, instance
         * fields, direct methods and virtual methods. The static fields are the ones that matter —
         * an AIDL `Stub` keeps every `TRANSACTION_` constant there, with its number in the
         * class's own `encoded_array` of static values.
         */
        private fun classData(off: Int, staticValuesOff: Int): Pair<List<Method>, List<Field>> {
            if (off <= 0) return emptyList<Method>() to emptyList()
            val cursor = Cursor(off)
            val staticFields = cursor.uleb()
            val instanceFields = cursor.uleb()
            val directMethods = cursor.uleb()
            val virtualMethods = cursor.uleb()
            if (staticFields + instanceFields + directMethods + virtualMethods > MAX_MEMBERS * 4) {
                throw Damaged()
            }
            val values = encodedValues(staticValuesOff)
            val fields = ArrayList<Field>()
            var fieldIndex = 0
            for (index in 0 until staticFields) {
                fieldIndex += cursor.uleb()
                cursor.uleb()
                val field = field(fieldIndex) ?: continue
                fields.add(Field(field.first, field.second, values.getOrNull(index)))
            }
            for (index in 0 until instanceFields) {
                fieldIndex += cursor.uleb()
                cursor.uleb()
                val field = field(fieldIndex) ?: continue
                fields.add(Field(field.first, field.second, null))
            }
            val methods = ArrayList<Method>()
            for (group in 0 until 2) {
                val total = if (group == 0) directMethods else virtualMethods
                var methodIndex = 0
                for (index in 0 until total) {
                    methodIndex += cursor.uleb()
                    val flags = cursor.uleb()
                    cursor.uleb()
                    val method = method(methodIndex) ?: continue
                    methods.add(method.copy(accessFlags = flags))
                }
            }
            return methods to fields
        }

        /** The static values of one class, as integers where they are integers. */
        private fun encodedValues(off: Int): List<Int?> {
            if (off <= 0 || off >= bytes.size) return emptyList()
            // `encoded_array` is a uleb128 count, not a fixed u4 — its values follow immediately.
            val cursor = Cursor(off)
            val size = cursor.uleb()
            if (size <= 0 || size > MAX_VALUES) return emptyList()
            val out = ArrayList<Int?>(size)
            for (index in 0 until size) out.add(encodedValue(cursor, 0))
            return out
        }

        /**
         * One `encoded_value`, walked to its end so the next one starts where it should. Only the
         * integer types keep their number; the rest is skipped by the size its own header states.
         */
        private fun encodedValue(cursor: Cursor, depth: Int): Int? {
            if (depth > 4) throw Damaged()
            val header = cursor.u1()
            val arg = header ushr 5
            return when (header and 0x1F) {
                0x00 -> { cursor.skip(1); null }                                  // byte
                0x02, 0x03, 0x04 -> cursor.signed(arg + 1)                        // short, char, int
                0x06, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1A, 0x1B -> {               // long, handles, refs
                    cursor.skip(arg + 1)
                    null
                }
                0x10, 0x11 -> { cursor.skip((arg + 1) * 2); null }                // float, double
                0x1C -> {                                                          // array
                    val size = cursor.uleb()
                    if (size > MAX_VALUES) throw Damaged()
                    for (index in 0 until size) encodedValue(cursor, depth + 1)
                    null
                }
                0x1D -> {                                                          // annotation
                    cursor.uleb()
                    val size = cursor.uleb()
                    if (size > MAX_VALUES) throw Damaged()
                    for (index in 0 until size) {
                        cursor.uleb()
                        encodedValue(cursor, depth + 1)
                    }
                    null
                }
                0x1E -> null                                                       // null
                0x1F -> if (arg != 0) 1 else 0                                     // boolean
                else -> throw Damaged()
            }
        }

        private fun type(index: Int): String? {
            if (index < 0 || index >= typeCount) return null
            val stringIndex = u4(typeIdsOff + index * 4)
            return string(stringIndex)?.let { typeName(it) }
        }

        private fun typeList(off: Int): List<String> {
            if (off <= 0 || off + 4 > bytes.size) return emptyList()
            val size = u4(off)
            if (size <= 0 || size > MAX_PARAMS * 8) return emptyList()
            val out = ArrayList<String>(size)
            for (index in 0 until size) {
                out.add(type(u2(off + 4 + index * 2)) ?: return out)
            }
            return out
        }

        /** `method_id_item`: class (u2), proto (u2), name (u4). */
        private fun method(index: Int): Method? {
            if (index < 0 || index >= methodCount) return null
            val base = methodIdsOff + index * 8
            val protoIndex = u2(base + 2)
            val name = string(u4(base + 4)) ?: return null
            val ret = proto(protoIndex) ?: return null
            return Method(name, ret.first, ret.second)
        }

        /** `proto_id_item`: shorty (u4), return type (u4), parameters (u4). */
        private fun proto(index: Int): Pair<String, List<String>>? {
            if (index < 0 || index >= protoCount) return null
            val base = protoIdsOff + index * 12
            val ret = type(u4(base + 4)) ?: return null
            return ret to typeList(u4(base + 8))
        }

        /** `field_id_item`: class (u2), type (u2), name (u4). */
        private fun field(index: Int): Pair<String, String>? {
            if (index < 0 || index >= fieldCount) return null
            val base = fieldIdsOff + index * 8
            val type = type(u2(base + 2)) ?: return null
            val name = string(u4(base + 4)) ?: return null
            return name to type
        }

        /** `string_data_item`: a uleb128 length, then MUTF-8 bytes to a NUL. Names are ASCII. */
        private fun string(index: Int): String? {
            strings[index]?.let { return it }
            if (index < 0 || index >= stringCount || stringIdsOff < 0) return null
            val dataOff = u4(stringIdsOff + index * 4)
            if (dataOff <= 0 || dataOff >= bytes.size) return null
            var cursor = dataOff
            var steps = 0
            while (cursor < bytes.size && steps < 5) {
                val byte = bytes[cursor].toInt() and 0xFF
                cursor++
                steps++
                if (byte and 0x80 == 0) break
            }
            val start = cursor
            while (cursor < bytes.size && bytes[cursor].toInt() != 0 && cursor - start < 512) cursor++
            if (cursor >= bytes.size) return null
            val builder = StringBuilder(cursor - start)
            for (position in start until cursor) {
                builder.append((bytes[position].toInt() and 0xFF).toChar())
            }
            val text = builder.toString()
            strings[index] = text
            return text
        }

        fun u1(off: Int): Int {
            if (off < 0 || off >= bytes.size) throw Damaged()
            return bytes[off].toInt() and 0xFF
        }

        fun u2(off: Int): Int {
            if (off < 0 || off + 2 > bytes.size) throw Damaged()
            return (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)
        }

        fun u4(off: Int): Int {
            if (off < 0 || off + 4 > bytes.size) throw Damaged()
            return (bytes[off].toInt() and 0xFF) or
                ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                ((bytes[off + 2].toInt() and 0xFF) shl 16) or
                ((bytes[off + 3].toInt() and 0xFF) shl 24)
        }

        /** A little-endian cursor for `class_data_item` and the encoded values. */
        private inner class Cursor(var offset: Int) {

            fun u1(): Int = this@Dex.u1(offset).also { offset++ }

            fun uleb(): Int {
                var result = 0
                var shift = 0
                while (true) {
                    val byte = u1()
                    result = result or ((byte and 0x7F) shl shift)
                    if (byte and 0x80 == 0) return result
                    shift += 7
                    if (shift > 28) throw Damaged()
                }
            }

            /** [count] little-endian bytes as a sign-extended integer. */
            fun signed(count: Int): Int {
                if (count <= 0 || count > 4) throw Damaged()
                var value = 0
                for (index in 0 until count) value = value or (u1() shl (index * 8))
                val shift = (4 - count) * 8
                return (value shl shift) shr shift
            }

            fun skip(count: Int) {
                if (count < 0 || offset + count > bytes.size) throw Damaged()
                offset += count
            }
        }
    }
}
