package de.hemati.steuerapp.data.db

import androidx.room.TypeConverter
import de.hemati.steuerapp.data.model.DeductionCategory
import de.hemati.steuerapp.data.model.VerdictSource

/** Room type converters for enum columns. */
class Converters {

    @TypeConverter
    fun fromDeductionCategory(value: DeductionCategory): String = value.name

    @TypeConverter
    fun toDeductionCategory(value: String): DeductionCategory =
        runCatching { DeductionCategory.valueOf(value) }
            .getOrDefault(DeductionCategory.NICHT_ABSETZBAR)

    @TypeConverter
    fun fromVerdictSource(value: VerdictSource): String = value.name

    /**
     * An unknown value can only come from a newer build writing a constant this one does
     * not know. Fall back to LOCAL: claiming "offline rules" for an unknown engine is the
     * conservative lie — claiming AI would assert that data left the device.
     */
    @TypeConverter
    fun toVerdictSource(value: String): VerdictSource =
        runCatching { VerdictSource.valueOf(value) }.getOrDefault(VerdictSource.LOCAL)
}
