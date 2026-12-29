package app.everkit.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.everkit.data.VaultState

/** What shows until the budget is open. Its own pages, from the owner's BudgetHQ app, are in the budget folder of the source. */
@Composable
internal fun BudgetDoor(m: AppViewModel, s: VaultState.Open, modifier: Modifier) {
    LaunchedEffect(s.id, m.budgetLocked) { if (m.budgetLocked == null) m.openBudget() }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(16.dp).widthIn(max = 640.dp), Arrangement.spacedBy(12.dp)) {
        val error = m.budgetError
        if (m.budgetLocked == true) {
            var pass by remember { mutableStateOf("") }
            Text("Your budget is locked.")
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), label = { Text("Passphrase") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), isError = error != null, supportingText = error?.let { { Text(it) } })
            Button({ m.openBudget(pass) }, enabled = pass.isNotEmpty() && m.busy == null) { Text("Unlock") }
        } else if (error != null) {
            Text(error); Quiet("Nothing has been removed.")
            Button({ m.closeBudget(); m.openBudget() }) { Text("Try again") }
        } else CircularProgressIndicator()
    }
}

/** Screenshots are blocked unless the owner allowed them on the budget's Security page. */
@Composable
internal fun budgetSecure(m: AppViewModel): Boolean { val b = m.budget ?: return true; return b.vm.settings.collectAsState().value?.secureScreen != false }
