package com.jlees.miedits

import com.jlees.miedits.logic.Feedback
import org.junit.Assert.assertEquals
import org.junit.Test

/** The About rows open the right form with the app's version filled in (spaces as %20, blank fields left out). */
class FeedbackTest {
    @Test fun formsCarryTheVersion() {
        assertEquals("${Feedback.REPO}/issues/new?template=bug_report.yml&version=1.0.0", Feedback.bugReport("1.0.0"))
        assertEquals("${Feedback.REPO}/issues/new?template=feature_request.yml&version=1.0%20dev", Feedback.featureRequest("1.0 dev"))
        assertEquals("${Feedback.REPO}/issues/new?template=x.yml", Feedback.issueForm("x.yml", "a" to null, "b" to " "))
    }
}
