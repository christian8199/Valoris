package com.example.data.remote

import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import com.squareup.moshi.Moshi
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

private class TradingPeriodsHistoryAdapter : JsonAdapter<YahooRegularTradingPeriodHistory>() {
    override fun fromJson(reader: JsonReader): YahooRegularTradingPeriodHistory? {
        return when (reader.peek()) {
            JsonReader.Token.NULL -> {
                reader.nextNull<Unit>()
                null
            }
            JsonReader.Token.BEGIN_OBJECT -> {
                val windows = mutableListOf<YahooTradingPeriodWindow>()
                reader.beginObject()
                while (reader.hasNext()) {
                    when (reader.nextName()) {
                        "regular" -> readPeriodMatrix(reader, windows)
                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                YahooRegularTradingPeriodHistory(windows)
            }
            JsonReader.Token.BEGIN_ARRAY -> {
                val windows = mutableListOf<YahooTradingPeriodWindow>()
                readPeriodMatrix(reader, windows)
                YahooRegularTradingPeriodHistory(windows)
            }
            else -> {
                reader.skipValue()
                null
            }
        }
    }

    override fun toJson(writer: JsonWriter, value: YahooRegularTradingPeriodHistory?) {
        writer.nullValue()
    }

    private fun readPeriodMatrix(reader: JsonReader, out: MutableList<YahooTradingPeriodWindow>) {
        when (reader.peek()) {
            JsonReader.Token.BEGIN_ARRAY -> {
                reader.beginArray()
                while (reader.hasNext()) {
                    when (reader.peek()) {
                        JsonReader.Token.BEGIN_ARRAY -> {
                            reader.beginArray()
                            while (reader.hasNext()) {
                                readWindow(reader)?.let(out::add)
                            }
                            reader.endArray()
                        }
                        JsonReader.Token.BEGIN_OBJECT -> {
                            readWindow(reader)?.let(out::add)
                        }
                        else -> reader.skipValue()
                    }
                }
                reader.endArray()
            }
            else -> reader.skipValue()
        }
    }

    private fun readWindow(reader: JsonReader): YahooTradingPeriodWindow? {
        if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
            reader.skipValue()
            return null
        }
        var start: Long? = null
        var end: Long? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "start" -> start = if (reader.peek() == JsonReader.Token.NULL) {
                    reader.nextNull<Unit>()
                    null
                } else {
                    reader.nextLong()
                }
                "end" -> end = if (reader.peek() == JsonReader.Token.NULL) {
                    reader.nextNull<Unit>()
                    null
                } else {
                    reader.nextLong()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        return YahooTradingPeriodWindow(start = start, end = end)
    }
}

object NetworkModule {
    private const val YAHOO_BASE_URL = "https://query1.finance.yahoo.com/"
    private const val OPEN_ER_BASE_URL = "https://open.er-api.com/"
    private const val FRANKFURTER_BASE_URL = "https://api.frankfurter.dev/"

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .add(YahooRegularTradingPeriodHistory::class.java, TradingPeriodsHistoryAdapter())
            .build()
    }

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(6, 5, TimeUnit.MINUTES))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header(
                        "User-Agent",
                        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"
                    )
                    .header("Accept", "application/json")
                    .build()
                chain.proceed(request)
            }
            .build()
    }

    val marketApiService: MarketApiService by lazy {
        Retrofit.Builder()
            .baseUrl(YAHOO_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(MarketApiService::class.java)
    }

    val openErFxService: OpenErFxService by lazy {
        Retrofit.Builder()
            .baseUrl(OPEN_ER_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(OpenErFxService::class.java)
    }

    val frankfurterFxService: FrankfurterFxService by lazy {
        Retrofit.Builder()
            .baseUrl(FRANKFURTER_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(FrankfurterFxService::class.java)
    }

    private const val LOGAM_MULIA_BASE_URL = "https://logam-mulia-api.iamutaki.workers.dev/"

    val logamMuliaApiService: LogamMuliaApiService by lazy {
        Retrofit.Builder()
            .baseUrl(LOGAM_MULIA_BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(LogamMuliaApiService::class.java)
    }
}
