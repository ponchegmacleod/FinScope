package dev.finscope.data

import dev.finscope.core.*
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.http.GET
import retrofit2.http.Streaming
import retrofit2.http.Url
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

interface RateService {
    @GET @Streaming suspend fun get(@Url relative: String): ResponseBody
}
data class Download(val rows: List<ExchangeRate>,val failed: Set<String>,val received: Set<String>)
@Singleton class RateDownloader @Inject constructor() {
    private val http=OkHttpClient.Builder().connectTimeout(9,TimeUnit.SECONDS).callTimeout(25,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    private fun service(url: String)=Retrofit.Builder().baseUrl(url).client(http).build().create(RateService::class.java)
    private val nbrb=service("https://api.nbrb.by/exrates/")
    private val nbp=service("https://api.nbp.pl/api/exchangerates/tables/")
    private val ecb=service("https://www.ecb.europa.eu/stats/eurofxref/")
    private val permits=Semaphore(3)
    private suspend fun RateService.fetch(relative: String) = permits.withPermit {
        get(relative).use { it.byteStream().bounded(20 shl 20) }
    }
    private suspend fun RateService.data(relative: String)=fetch(relative).toString(Charsets.UTF_8)
    suspend fun download(needed: Set<String>,start: Long,today: Long,extended: Boolean=true): Download = withContext(Dispatchers.IO) {
        val codes=needed.filterTo(linkedSetOf(),::isCurrency)
        val from=(start-7L).coerceIn(today-36525,today)
        val answers=listOf(
            async {
                runSource("НБРБ") { rows ->
                    rows+=OfficialRates.nbrb(nbrb.data("rates?periodicity=0&ondate=${today.date()}"),codes)
                    if (from<today) {
                        val series=OfficialRates.nbrbSeries(nbrb.data("currencies"),codes)
                        for (s in series.filter { it.first<=today && it.last>=from }) {
                            var first=maxOf(s.first,from,16983L)
                            while (first<today && first<=s.last) {
                                val last=minOf(first+360,s.last,today)
                                val path="rates/dynamics/${s.id}?startdate=${first.date()}&enddate=${last.date()}"
                                rows+=OfficialRates.nbrb(nbrb.data(path),codes,s)
                                first=last+1
                            }
                        }
                    }
                }
            },
            async {
                runSource("NBP") { rows ->
                    var end=today
                    while (end>=from) {
                        val first=maxOf(end-89L,from)
                        val path="a/${first.date()}/${end.date()}/?format=json"
                        try { rows+=OfficialRates.nbp(nbp.data(path),codes) }
                        catch (e: retrofit2.HttpException) { if(e.code()!=404) throw e }
                        end=first-1
                    }
                }
            },
            async {
                runSource("ЕЦБ") { rows ->
                    val file=if (extended && today-from>89) "eurofxref-hist.xml" else "eurofxref-hist-90d.xml"
                    rows+=OfficialRates.ecb(ecb.fetch(file),codes,from,today)
                }
            }
        ).awaitAll()
        Download(answers.flatMap { it.first }.filter { it.day<=today }.distinctBy { it.id },
            answers.filterNot { it.third }.mapTo(linkedSetOf()) { it.second },
            answers.filter { it.first.isNotEmpty() }.mapTo(linkedSetOf()) { it.second })
    }
    private suspend fun runSource(name: String, action: suspend (MutableList<ExchangeRate>)->Unit): Triple<List<ExchangeRate>,String,Boolean> {
        val rows=mutableListOf<ExchangeRate>()
        return try { action(rows); Triple(rows,name,rows.isNotEmpty()) }
        catch (e: CancellationException) { throw e }
        catch (_:Exception) { Triple(rows,name,false) }
    }
}
