package com.novaai.app.ui.components

/** কোনো কিছু মোছার আগে একবার জিজ্ঞেস করে। */
fun confirmDelete(ctx: android.content.Context, what: String, action: () -> Unit) {
    android.app.AlertDialog.Builder(ctx)
        .setTitle("মুছে ফেলবে?")
        .setMessage("$what মুছলে আর ফেরত আনা যাবে না।")
        .setNegativeButton("না", null)
        .setPositiveButton("হ্যাঁ, মুছো") { _, _ -> action() }
        .show()
}
