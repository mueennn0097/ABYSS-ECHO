package com.example.ui.screens.comms

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.domain.model.CommsActionRecord
import com.example.domain.model.CommsChannel
import com.example.domain.model.OperationalState
import com.example.ui.components.CompanionTopHeader
import com.example.ui.components.ConfirmationActionDialog
import com.example.ui.components.GlassSurfaceCard
import com.example.ui.components.SectionLabel
import com.example.ui.components.StateNoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.BlueAccentSoft
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.CyanAccentSoft
import com.example.ui.theme.IvoryBorder
import com.example.ui.theme.MintAccent
import com.example.ui.theme.MintAccentSoft
import com.example.ui.theme.PeachAccent
import com.example.ui.theme.PeachAccentSoft
import com.example.ui.theme.VioletAccent
import com.example.ui.theme.VioletAccentSoft

@Composable
fun CommsScreen(
    onBack: () -> Unit,
    viewModel: CommsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var recipientName by remember { mutableStateOf("") }
    var destinationNumber by remember { mutableStateOf("") }
    var messageText by remember { mutableStateOf("") }

    val contactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.onContactsPermissionResult(granted)
    }

    val callPhonePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.requestDispatch(CommsChannel.DIRECT_CALL, recipientName, destinationNumber, messageText)
    }

    if (state.pendingRequest != null) {
        val req = state.pendingRequest!!
        val channelDisclaimer = when (req.channel) {
            CommsChannel.PHONE_DIALER -> "\n\nNote: Opening the Android Phone Dialer prepares the number; call is not placed automatically."
            CommsChannel.DIRECT_CALL -> "\n\nNote: Places a phone call immediately if CALL_PHONE permission is granted; otherwise opens the dialer."
            CommsChannel.SMS_COMPOSER -> "\n\nNote: Opens your default Android SMS app with prepared recipient and text. It is NOT sent automatically."
            CommsChannel.WHATSAPP -> "\n\nNote: Opens WhatsApp or web redirect with pre-filled message. It is NOT sent automatically."
        }
        ConfirmationActionDialog(
            title = "Confirm ${req.channel.displayName}",
            body = "Proceed with ${req.recipientName.ifBlank { req.destination }} (${req.destination})?" +
                (if (req.messageBody.isNotBlank()) "\n\n\"${req.messageBody}\"" else "") + channelDisclaimer,
            confirmLabel = if (req.channel == CommsChannel.DIRECT_CALL) "Call Now" else "Approve & Open",
            onConfirm = viewModel::confirmPendingDispatch,
            onDismiss = viewModel::dismissPendingDispatch,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 720.dp),
        ) {
            CompanionTopHeader(
                title = "Calling & Messaging",
                subtitle = "Safety-Gated Companion Comms",
                state = state.aiServiceState,
                onBack = onBack,
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                state.lastOutcomeNote?.let { note ->
                    item {
                        StateNoticeBanner(
                            state = state.lastOutcomeState,
                            title = "Comms Action Status",
                            body = note,
                        )
                    }
                }

                // Phonebook Contacts Strip
                item {
                    GlassSurfaceCard(shape = RoundedCornerShape(24.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(MintAccentSoft),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Contacts,
                                        contentDescription = null,
                                        tint = MintAccent,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = "Phonebook Contacts",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            }
                            StatusBadge(
                                state = if (state.hasContactsPermission) OperationalState.CONNECTED else OperationalState.UNAVAILABLE,
                                customLabel = if (state.hasContactsPermission) "LINKED" else "NO PERMISSION",
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (!state.hasContactsPermission) {
                            Text(
                                text = "Grant contact permissions to select real phone contacts for calling and messaging.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Button(
                                onClick = { contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS) },
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(containerColor = MintAccent),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("comms_grant_contacts_button"),
                            ) {
                                Text("Load Phone Contacts")
                            }
                        } else if (state.availableContacts.isEmpty()) {
                            Text(
                                text = "No phone contacts found or searching…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(state.availableContacts.take(8)) { contact ->
                                    val palette = listOf(
                                        BlueAccent to BlueAccentSoft,
                                        VioletAccent to VioletAccentSoft,
                                        CyanAccent to CyanAccentSoft,
                                        MintAccent to MintAccentSoft,
                                        PeachAccent to PeachAccentSoft,
                                    )
                                    val (fg, bg) = palette[(contact.name.hashCode().and(0x7fffffff)) % palette.size]
                                    Surface(
                                        onClick = {
                                            recipientName = contact.name
                                            destinationNumber = contact.phoneNumber
                                        },
                                        shape = RoundedCornerShape(50),
                                        color = bg,
                                        border = BorderStroke(1.dp, fg.copy(alpha = 0.2f)),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(Color.White),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = contact.name.firstOrNull()?.uppercase() ?: "?",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = fg,
                                                )
                                            }
                                            Text(
                                                text = contact.name,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Compose & Dispatch Card
                item {
                    SectionLabel("Compose & Dispatch")
                    GlassSurfaceCard(shape = RoundedCornerShape(26.dp)) {
                        OutlinedTextField(
                            value = recipientName,
                            onValueChange = {
                                recipientName = it
                                if (state.hasContactsPermission) {
                                    viewModel.loadContacts(it)
                                }
                            },
                            label = { Text("Recipient Name") },
                            singleLine = true,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("comms_recipient_input"),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = destinationNumber,
                            onValueChange = { destinationNumber = it },
                            label = { Text("Phone Number / Destination") },
                            singleLine = true,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("comms_destination_input"),
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = messageText,
                            onValueChange = { messageText = it },
                            label = { Text("Message Body / Context") },
                            maxLines = 3,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("comms_message_input"),
                        )
                        Spacer(modifier = Modifier.height(14.dp))
                        // Spacious 2x2 channel grid so labels never crowd
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        viewModel.requestDispatch(CommsChannel.PHONE_DIALER, recipientName, destinationNumber, messageText)
                                    },
                                    shape = RoundedCornerShape(50),
                                    colors = ButtonDefaults.buttonColors(containerColor = MintAccent),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("comms_make_call_button"),
                                ) {
                                    Icon(Icons.Rounded.Call, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Call")
                                }
                                Button(
                                    onClick = {
                                        viewModel.requestDispatch(CommsChannel.SMS_COMPOSER, recipientName, destinationNumber, messageText)
                                    },
                                    shape = RoundedCornerShape(50),
                                    colors = ButtonDefaults.buttonColors(containerColor = BlueAccent),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("comms_send_sms_button"),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Send, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("SMS")
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = {
                                        viewModel.requestDispatch(CommsChannel.WHATSAPP, recipientName, destinationNumber, messageText)
                                    },
                                    shape = RoundedCornerShape(50),
                                    colors = ButtonDefaults.buttonColors(containerColor = CyanAccent),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("comms_send_whatsapp_button"),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.Message, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("WhatsApp")
                                }
                                OutlinedButton(
                                    onClick = {
                                        callPhonePermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                                    },
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, VioletAccent.copy(alpha = 0.35f)),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = VioletAccent),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("comms_direct_call_button"),
                                ) {
                                    Icon(Icons.Rounded.PhoneInTalk, null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Direct Call")
                                }
                            }
                        }
                    }
                }

                item {
                    SectionLabel("Audit Trail (${state.logs.size})")
                }

                if (state.logs.isEmpty()) {
                    item {
                        GlassSurfaceCard(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            elevation = 0.dp,
                        ) {
                            Text(
                                text = "No communication actions recorded yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(state.logs, key = { it.id }) { record ->
                        CommsAuditCard(record = record)
                    }
                }
            }
        }
    }
}

@Composable
private fun CommsAuditCard(record: CommsActionRecord) {
    GlassSurfaceCard(
        borderColor = IvoryBorder,
        shape = RoundedCornerShape(22.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = record.channel.displayName,
                style = MaterialTheme.typography.labelSmall,
                color = BlueAccent,
            )
            StatusBadge(state = record.outcomeState)
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "${record.recipientName} (${record.destination})",
            style = MaterialTheme.typography.titleMedium,
        )
        if (record.messageBody.isNotBlank()) {
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = "\"${record.messageBody}\"",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = record.statusNote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = formatTimestamp(record.timestampMs),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
