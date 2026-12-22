package com.example.data.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class PhoneContact(
    val id: String,
    val name: String,
    val phoneNumber: String,
    val label: String = "Phone",
)

@Singleton
class DeviceContactsManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun searchContacts(query: String, maxResults: Int = 25): List<PhoneContact> = withContext(Dispatchers.IO) {
        if (!hasContactsPermission()) return@withContext emptyList()
        val cleanQuery = query.trim()
        val results = mutableListOf<PhoneContact>()
        val seenNumbers = mutableSetOf<String>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
        )

        val selection = if (cleanQuery.isNotEmpty()) {
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?"
        } else {
            null
        }
        val selectionArgs = if (cleanQuery.isNotEmpty()) {
            arrayOf("%$cleanQuery%")
        } else {
            null
        }

        try {
            // Avoid appending LIMIT in sortOrder, which throws IllegalArgumentException on strict Android 11+ providers.
            val cursor = context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
            )
            cursor?.use { c ->
                val idIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)

                while (c.moveToNext() && results.size < maxResults) {
                    val id = if (idIdx >= 0) c.getString(idIdx) ?: "" else ""
                    val name = if (nameIdx >= 0) c.getString(nameIdx) ?: "Unknown" else "Unknown"
                    val number = if (numIdx >= 0) c.getString(numIdx) ?: "" else ""
                    val normalizedNum = number.filter { it.isDigit() || it == '+' }
                    if (number.isNotBlank() && seenNumbers.add("$name|$normalizedNum")) {
                        val typeInt = if (typeIdx >= 0) c.getInt(typeIdx) else ContactsContract.CommonDataKinds.Phone.TYPE_OTHER
                        val customLabel = if (labelIdx >= 0) c.getString(labelIdx) else null
                        val typeLabel = ContactsContract.CommonDataKinds.Phone
                            .getTypeLabel(context.resources, typeInt, customLabel)
                            .toString()
                        results.add(
                            PhoneContact(
                                id = id,
                                name = name,
                                phoneNumber = number,
                                label = typeLabel.ifBlank { "Phone" },
                            ),
                        )
                    }
                }
            }
        } catch (_: Exception) {
            // Permission revoked or database unavailable
        }
        results
    }

    suspend fun getRecentOrFrequentContacts(): List<PhoneContact> = withContext(Dispatchers.IO) {
        searchContacts("")
    }
}
