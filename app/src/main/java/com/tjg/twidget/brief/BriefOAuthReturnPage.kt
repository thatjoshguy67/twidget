package com.tjg.twidget.brief

import android.content.Context
import com.tjg.twidget.R
import com.tjg.twidget.core.AppLocales

/** Static HTML only: never reflect OAuth parameters, account details or credentials. */
internal object BriefOAuthReturnPage {
    fun html(context: Context, valid: Boolean, appPackage: String, pending: Boolean = false): String {
        val brief = context.getString(R.string.brief_title)
        val title = context.getString(when {
            pending -> R.string.brief_chatgpt_return_pending_title
            valid -> R.string.brief_chatgpt_return_connected_title
            else -> R.string.brief_chatgpt_return_failed_title
        })
        val message = when {
            pending -> context.getString(R.string.brief_chatgpt_return_pending_message, brief)
            valid -> context.getString(R.string.brief_chatgpt_return_connected_message, brief)
            else -> context.getString(R.string.brief_chatgpt_return_failed_message)
        }
        val brand = context.getString(R.string.brief_chatgpt_return_brand, brief)
        val action = context.getString(R.string.brief_chatgpt_return_action)
        require(appPackage.matches(Regex("[a-zA-Z0-9_.]+")))
        val returnUrl = "$appPackage.oauth://return"
        val language = AppLocales.formattingLocale(context).language
        return """<!doctype html><html lang="${escape(language)}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Twidget</title><style>
            :root{color-scheme:light dark}*{box-sizing:border-box}body{margin:0;min-height:100svh;display:grid;place-items:center;padding:24px;background:#f1f1f3;color:#17171a;font-family:system-ui,sans-serif}main{width:min(100%,380px);background:#fcfcff;border-radius:28px;padding:32px}small{color:#387aff;font-weight:600}h1{font-size:24px;line-height:1.2;margin:20px 0 12px}p{font-size:16px;line-height:1.6;margin:0;color:#68686e}@media(prefers-color-scheme:dark){body{background:#010102;color:#fff}main{background:#17171a}p{color:#b6b6bf}}
            a{display:block;margin-top:24px;padding:14px 20px;border-radius:24px;background:#387aff;color:white;text-decoration:none;text-align:center;font-weight:600}</style></head><body><main><small>${escape(brand)}</small><h1>${escape(title)}</h1><p>${escape(message)}</p><a href="$returnUrl">${escape(action)}</a></main>${if (valid || pending) "<script>setTimeout(function(){location.href=\"$returnUrl\"},400)</script>" else ""}</body></html>"""
    }

    private fun escape(value: String) = buildString {
        value.forEach { char ->
            when (char) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(char)
            }
        }
    }
}
