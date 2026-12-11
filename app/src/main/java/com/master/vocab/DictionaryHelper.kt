package com.master.vocab

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.widget.Toast
import androidx.browser.customtabs.CustomTabColorSchemeParams
import androidx.browser.customtabs.CustomTabsIntent
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object DictionaryHelper {

    private const val BASE_DICT_URL = "https://en.dict.naver.com/#/search?query="

    fun openExternalDictionary(context: Context, rawWord: String) {
        val word = rawWord.trim()
        if (word.isEmpty()) {
            Toast.makeText(context, "검색할 단어가 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }

        if (!isNetworkAvailable(context)) {
            Toast.makeText(context, "인터넷 연결이 없어 외부 사전을 열 수 없습니다.", Toast.LENGTH_SHORT).show()
            return
        }

        val uri = try {
            val encodedWord = URLEncoder.encode(word, StandardCharsets.UTF_8.toString())
            Uri.parse(BASE_DICT_URL + encodedWord)
        } catch (e: Exception) {
            Toast.makeText(context, "단어 주소를 생성하는 중 오류가 발생했습니다.", Toast.LENGTH_SHORT).show()
            return
        }

        try {
            val colorParams = CustomTabColorSchemeParams.Builder()
                .setToolbarColor(Color.parseColor("#0F172A"))
                .build()

            val customTabsIntent = CustomTabsIntent.Builder()
                .setDefaultColorSchemeParams(colorParams)
                .setShowTitle(true)
                .setUrlBarHidingEnabled(true)
                .build()

            if (context !is Activity) {
                customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

            customTabsIntent.launchUrl(context, uri)
        } catch (e: Exception) {
            openFallbackBrowser(context, uri)
        }
    }

    private fun openFallbackBrowser(context: Context, uri: Uri) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "웹 페이지를 열 수 있는 브라우저 앱이 없습니다.", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, "외부 사전을 여는 중 오류가 발생했습니다.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val connectivityManager =
            context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false

        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
}
