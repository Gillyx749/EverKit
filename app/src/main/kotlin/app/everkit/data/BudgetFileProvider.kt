package app.everkit.data

import androidx.core.content.FileProvider

/** Android allows only one provider of each class, and the camera already uses the plain one. */
class BudgetFileProvider : FileProvider()
