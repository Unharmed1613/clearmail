package eu.clearmail.app.ui

import android.content.res.Resources
import eu.clearmail.app.R
import eu.clearmail.app.mail.MailProblem

/** What went wrong, in a sentence. */
fun problemDetail(res: Resources, problem: MailProblem): String = res.getString(
    when (problem) {
        MailProblem.NO_CONNECTION -> R.string.problem_no_connection
        MailProblem.SIGN_IN -> R.string.problem_sign_in
        MailProblem.CERTIFICATE -> R.string.problem_certificate
        MailProblem.SERVER -> R.string.problem_server
        MailProblem.MESSAGE_GONE -> R.string.problem_message_gone
        MailProblem.NO_SPACE -> R.string.problem_no_space
    },
)

/** The line above a list: which account, and what is wrong with it. */
fun problemText(res: Resources, problem: MailProblem, email: String): String = res.getString(
    R.string.problem_of_account,
    email,
    if (problem == MailProblem.SIGN_IN) res.getString(R.string.problem_sign_in_short) else problemDetail(res, problem),
)
