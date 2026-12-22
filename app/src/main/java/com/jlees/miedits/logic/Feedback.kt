// Feedback on GitHub: the addresses of the app's issue forms (.github/ISSUE_TEMPLATE), with what the app already knows
// filled in (its version), so reports say what they were made on. Each form tags its issues (bug, enhancement). Nothing
// is sent until the person submits the form on GitHub themselves. (From the mi-brand skill's scaffold/feedback.)
package com.jlees.miedits.logic

import java.net.URLEncoder

object Feedback {
    const val REPO = "https://github.com/mi-app-hub/mi-edits"

    fun bugReport(version: String) = issueForm("bug_report.yml", "version" to version)
    fun featureRequest(version: String) = issueForm("feature_request.yml", "version" to version)

    /**
     * A bug report for [p], filled in: its title, what was being done and the steps before it, the error, [version] and
     * [phone] ("Pixel 8, Android 16"). The error is cut to keep the link within what a browser takes.
     */
    fun problemReport(version: String, phone: String, p: Problem): String = issueForm("bug_report.yml",
        "title" to p.title,
        "version" to version,
        "what" to "${p.title}.\nIt happened while: ${p.what}.",
        "steps" to p.steps.takeLast(10).mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n").ifEmpty { null },
        "error" to p.details.take(3500),
        "phone" to phone,
    )

    /** A new issue from form [template], with [fields] (form field id → value) filled in; blank ones left out. */
    fun issueForm(template: String, vararg fields: Pair<String, String?>): String =
        "$REPO/issues/new?template=$template" + fields.filter { !it.second.isNullOrBlank() }
            .joinToString("") { (k, v) -> "&$k=" + URLEncoder.encode(v, "UTF-8").replace("+", "%20") }
}
