package com.grandma.omni.calls.web

/**
 * Small synthetic pages that mirror the markup of the real pages. All numbers are fake
 * (69000000xx / 21000000xx); no real page content is stored in the repository.
 */
object WebFixtures {

    /** Rank digits of white-pages.gr labels: 1 Επικίνδυνος … 5 Χρήσιμος. */
    val WP_LABELS = mapOf(1 to "Επικίνδυνος", 2 to "Ενοχλητικός", 3 to "Ουδέτερος", 4 to "Ασφαλής", 5 to "Χρήσιμος")

    /**
     * A white-pages.gr number page (https://www.white-pages.gr/arithmos/N) with the given visible
     * comments (rank digits, first page only), header total, danger % and, for pages with several
     * comment pages, the per-label filter block (rank digit -> count over all pages).
     */
    fun numberPage(
        number: String,
        ranks: List<Int>,
        total: Int = ranks.size,
        dangerPct: Int = 0,
        filter: Map<Int, Int>? = null,
    ): String {
        val comments = if (total == 0) {
            // A number without ratings shows one placeholder comment without an id.
            """<div class="comments-container comment-list shadow-container ">
<div class="comment-item"><div class="td-rank"><strong class="rank r3">Ουδέτερος</strong></div>
<div class="comment"><p class="comment-text comment-text-default"><strong class="comment-heading">Μήνυμα από το διαχειριστή</strong> Βοηθήστε άλλους επισκέπτες.</p></div></div></div>"""
        } else {
            val items = ranks.mapIndexed { i, r ->
                val label = WP_LABELS.getValue(r)
                """      <div class="comment-item  " id="id-comment${700000000 + i}">  <div class="td-rank">  <strong class="rank r$r">$label</strong>  </div>
<div class="comment">  <p class="comment-text">Σχόλιο $i</p>
<div class="flex-between"><p class="flex"><span class="td-rank2">  <strong class="rank r$r">$label</strong>  </span>
<span class="date"><i class="fa fa-clock-o"></i>05/11/2026</span>
<a class="like plus " data-idcomment="${700000000 + i}" href="#" title="Συστήνω"><i class="fa fa-thumbs-o-up"><span class="plus-text">0</span></i></a></p>
<p class="comment-buttons"><a class="reply-button" data-idcomment="${700000000 + i}" href="#"><span>Κάντε απάντηση</span></a></p>
</div>    </div>  </div>"""
            }.joinToString("  ")
            val filterBlock = filter?.let { f ->
                """<div id="filter-rank-only">   <div id="filter-rank">""" + f.entries.joinToString(" ") { (r, n) ->
                    """<a href="/arithmos/$number/r/$r" class="r$r">${WP_LABELS.getValue(r)} <span class="badge">$n</span></a>"""
                } + "</div>    </div>"
            }.orEmpty()
            val pages = if (filter != null) {
                """<ul id="pagination">   <li><a class="current" rel="nofollow" href="/arithmos/$number" data-page="1">1</a></li>
<li><a href="/arithmos/$number/p/2" data-page="2">2</a></li></ul>"""
            } else ""
            filterBlock + """<div class="comments-container  comment-list shadow-container ${if (filter != null) "comments-pagination" else ""}">""" +
                items + "</div>" + pages
        }
        return """<!DOCTYPE html>
<html lang="el"><head><meta charset="utf-8"><title>$number – Αριθμός αξιολογήσεων: $total×</title>
<script> var cisApp={ recatpchaLoaded:  false  }; </script></head>
<body id="nohome" class="ctrl-number ">
<div id="header"><form method="post" action="/search"><input type="text" name="search" id="search" value="$number"></form></div>
<div id="content">    <h2>Στατιστικά</h2>
<table class="first detail "><tbody>  <tr class="tr"><td id="progress-bar-desc" class="td22"><strong>Βαθμός του κινδύνου:</strong></td>
<td class="td78"><div id="progress-bar-wrapper"><div id="progress-bar-inner" class="progress-bar-rank5"><span id="progress-bar-inner-text">$dangerPct %</span></div></div></td></tr>
<tr class="tr"><td class="td22"><strong>Αριθμός αξιολογήσεων:</strong></td><td class="td78"><span id="count-comments">$total</span> <span>&times;</span></td></tr>
</tbody></table>
<div id="number-form-wrapper"><form id="comment-form" method="post" action="/arithmos/$number">
<div id="select-wrapper"><div id="rank-wrapper1" class="rank "><label for="rank1">Επικίνδυνος <input type="radio" value="1" id="rank1" name="rank"></label></div>
<div id="rank-wrapper5" class="rank "><label for="rank5">Χρήσιμος <input type="radio" value="5" id="rank5" name="rank"></label></div></div>
<input type="hidden" name="recaptchaKey" value="test-key"><div id="recaptcha-comment-wrapper"></div>
</form></div>
<div id="comments"><h2>Σχόλια για τον αριθμό <strong class="cislo">$number</strong></h2></div>
$comments
<div id="sidebar"><h2>Άλλοι αριθμοί στη βάση δεδομένων</h2><div class="cloud"><strong><a class="n" href="/arithmos/6900000999">6900000999</a></strong></div></div>
</div></body></html>"""
    }

    /** A "please prove you are human" page instead of a number page. */
    val CAPTCHA_PAGE = """<!DOCTYPE html><html><head><title>Έλεγχος ασφαλείας</title></head><body>
<h1>Επιβεβαίωση</h1><form method="post" action="/captcha/check"><div class="g-recaptcha" data-sitekey="x"></div>
<input type="submit" value="OK"></form></body></html>"""

    /** white-pages.gr homepage, cut down to the parts the parser reads plus some noise. */
    val WHITE_PAGES_HOME = """
<!DOCTYPE html>
<html lang="el"><head><meta charset="utf-8"><title>Αναζήτηση αριθμού τηλεφώνου</title>
<!--[if lt IE 9]><script src="//example.invalid/html5.js"></script><![endif]-->
</head>
<body id="home" class="ctrl-index ">
<div id="header"><p id="logo"><a rel="nofollow" href="/" title="Αρχική σελίδα">logo</a></p>
<form method="post" action="/search"><input type="text" name="search" id="search" placeholder="+30 123 456 789"></form></div>
<div id="main-wrapper"> <div id="content">
<div class="ad"><a href="https://play.google.com/store/apps/details?id=x">App</a></div>
<div class="comments-list"><h2>Πρόσφατες αξιολογήσεις των αριθμών τηλεφώνου</h2>
  <a class="comments-item " href="/arithmos/6900000001" title="Σχολιαζόμενος αριθμός 6900000001"><strong>6900000001</strong><span class="hidden-440 rank r-1">Επικίνδυνος</span>  <p style="width:27px" class="skeleton-row" id="id-comment500000001"></p>  </a>
  <a class="comments-item " href="/arithmos/6900000001" title="Σχολιαζόμενος αριθμός 6900000001"><strong>6900000001</strong><span class="hidden-440 rank r-1">Επικίνδυνος</span>  <p style="width:405px" class="skeleton-row" id="id-comment500000002"></p>  </a>
  <a class="comments-item " href="/arithmos/2100000002" title="Σχολιαζόμενος αριθμός 2100000002"><strong>2100000002</strong><span class="hidden-440 rank r-5">Χρήσιμος</span>  <p style="width:157px" class="skeleton-row" id="id-comment500000003"></p>  </a>
  <a
     title="Σχολιαζόμενος αριθμός 6900000003" href="/arithmos/306900000003" class="comments-item"><strong>+306900000003</strong>
     <span class="rank hidden-440 r-2">  Ενοχλητικός </span> <p id="id-comment500000004" class="skeleton-row"></p></a>
  <a class="comments-item " href="/arithmos/6900000004" title="x"><strong>6900000004</strong><span class="hidden-440 rank r-4">Ασφαλής</span><p class="skeleton-row" id="id-comment500000005"></p></a>
  <a class="comments-item " href="/arithmos/6900000004" title="x"><strong>6900000004</strong><span class="hidden-440 rank r-3">Ουδέτερος</span><p class="skeleton-row" id="id-comment500000006"></p></a>
</div>
<div class="hidden" id="tkn">0000</div>
<h2>Αριθμοί τηλεφώνου</h2>
<div id="tabs">
<ul> <li><a href="" id="id-tab1">Οι πιο περιζήτητοι αριθμοί</a></li> <li><a href="" id="id-tab2">Πρόσφατα προστέθηκαν</a></li> <li><a href="" id="id-tab3">Πρόσφατα αναζητήθηκαν</a></li> </ul>
<div id="tabs-content">  <div id="tab1" class="tab">
<div class="ttable">   <div class="row"><a href="arithmos/2100000008" title="2100000008"><strong>2100000008</strong><span class="ccount">19 620 <i class="fa fa-eye"></i></span></a></div>
   <div class="row"><a href="arithmos/2100000008" title="2100000008"><strong>2100000008</strong><span class="ccount">1 000 <i class="fa fa-eye"></i></span></a></div>
</div>
<div class="ttable">   <div class="row"><a href="arithmos/6900000009" title="6900000009"><strong>6900000009</strong><span class="ccount">57 <i class="fa fa-commenting"></i></span></a></div>
</div>
<div class="clear"></div>
</div>   <div id="tab2" class="tab">
<div class="cloud">   <strong><a class="n" href="/arithmos/306900000010" title="Αναζήτηση του αριθμού +306900000010 (6900000010, 00306900000010)"> +306900000010 </a></strong>
  <strong><a class="n" href="/arithmos/2100000011" title="Αναζήτηση του αριθμού 2100000011"> 2100000011 </a></strong>   <div class="clear"></div>
</div>
</div>   <div id="tab3" class="tab">
<div class="cloud">   <strong><a class="n" href="/arithmos/2100000012" title="Αναζήτηση του αριθμού 2100000012"> 2100000012 </a></strong>
  <strong><a class="n" href="/arithmos/00447000000013" title="Αναζήτηση του αριθμού 00447000000013"> 00447000000013 </a></strong>   <div class="clear"></div>
</div>
</div> </div>
</div>    </div>    <div id="sidebar">  <h2 class="nuisance">Ενοχλητικοί αριθμοί</h2>
<dl class="nuisance">   <dt><strong><a class="n" href="/arithmos/306900000005" title="Ενοχλητικός αριθμός +306900000005 (6900000005, 00306900000005)">+306900000005</a></strong></dt><dd id="har-500000010"></dd>
   <dt><strong><a class="n" href="/arithmos/2100000006" title="Ενοχλητικός αριθμός 2100000006">2100000006</a></strong></dt><dd id="har-500000011"></dd>  </dl>
<div class="ad"><strong><a href="https://play.google.com/store/apps/details?id=x">Google Play</a></strong></div>
<h2 class="unsafe">Επικίνδυνοι αριθμοί</h2>
<dl class="unsafe">   <dt><strong><a class="n" href="/arithmos/2100000007" title="Επικίνδυνος αριθμός 2100000007">2100000007</a></strong></dt><dd id="dan-500000020"></dd>
   <dt><strong><a class="n" href="/arithmos/2100000007" title="Επικίνδυνος αριθμός 2100000007">2100000007</a></strong></dt><dd id="dan-500000021"></dd>
   <dt><strong><a class="n" href="/arithmos/6900000001" title="Επικίνδυνος αριθμός 6900000001">6900000001</a></strong></dt><dd id="dan-500000001"></dd>  </dl>
<h2>Τυπολογία των αριθμών στη βάση δεδομένων</h2>
<style> #har-500000010:after { content: "Ενοχλητικος" } #dan-500000020:after { content: "απατη" } </style>
</div>
<div id="footer"><a href="/kodikoi-klisis">Κωδικοί κλήσης</a></div>
</body></html>
""".trimIndent()

    /** poiosmekalese.gr/phone/recent, cut down: the "latest reviews" grid plus another card list that must be ignored. */
    val PMK_RECENT = """
<!DOCTYPE html>
<html lang="el"><head><title>Αριθμοί που ελέγχθηκαν πρόσφατα</title>
<style> .dark .prefix-hub-prefix-card.phone-tail-card { color: red } </style></head>
<body>
<section class="relative py-20"><h1 class="text-3xl">Αριθμοί που ελέγχθηκαν πρόσφατα</h1></section>
<section class="py-12 bg-gray-50">
  <div class="container"><div class="max-w-5xl mx-auto">
    <style>
        .latest-reviews-block .phone-tail-card{min-width:0}
    </style>
    <section class="latest-reviews-block" aria-labelledby="recent-phones-list-heading">
      <h2 id="recent-phones-list-heading" class="text-xl font-bold">
          Τελευταίες κριτικές για άλλους αριθμούς
      </h2>
      <div class="grid grid-cols-1 md:grid-cols-2 gap-4">
        <a href="https://poiosmekalese.gr/phone/306900000101" class="phone-tail-card card-flat block bg-white rounded-2xl p-4 group">
          <div class="flex flex-wrap items-center gap-2 mb-2">
            <span class="font-semibold text-gray-900">
                +30 690 000 0101
            </span>
            <span class="text-sm text-gray-600">Vodafone</span>
            <span class="inline-flex items-center px-2 text-xs phone-tail-badge phone-tail-badge--danger bg-red-100">
                Επικίνδυνη
            </span>
          </div>
          <div class="mb-2"><div class="inline-flex items-center gap-1"><div class="flex items-center text-sm">
            <i class="not-italic fas fa-star text-yellow-400 "></i>
            <i class="not-italic fas fa-star-half-alt text-yellow-400 "></i>
            <i class="not-italic fas fa-star text-gray-300 " aria-hidden="true"></i>
          </div></div></div>
          <div class="phone-tail-card-meta text-xs text-gray-500 mt-2">
              14 κριτικές

                  · 1.8/5
          </div>
        </a>
        <a href="https://poiosmekalese.gr/phone/302100000102" class="phone-tail-card card-flat block bg-white rounded-2xl p-4 group">
          <div class="flex flex-wrap items-center gap-2 mb-2">
            <span class="font-semibold text-gray-900">
                +30 21 0000 0102
            </span>
            <span class="text-sm text-gray-600">COSMOTE</span>
            <span class="inline-flex items-center px-2 text-xs phone-tail-badge phone-tail-badge--warning bg-yellow-100">
                Ανεπιθύμητη
            </span>
          </div>
          <p class="text-sm text-gray-600 latest-review-snippet">Είπαν ότι είναι 3 κριτικές από την τράπεζα, μάλλον απάτη.</p>
          <div class="phone-tail-card-meta text-xs text-gray-500 ">
              1 κριτική

          </div>
        </a>
        <a href="https://poiosmekalese.gr/phone/306900000103" class="phone-tail-card card-flat block bg-white rounded-2xl p-4 group">
          <div class="flex flex-wrap items-center gap-2 mb-2">
            <span class="font-semibold text-gray-900"> +30 690 000 0103 </span>
            <span class="text-sm text-gray-600">Nova</span>
            <span class="inline-flex px-2 text-xs phone-tail-badge phone-tail-badge--neutral bg-gray-100"> Ουδέτερη </span>
          </div>
          <div class="phone-tail-card-meta text-xs text-gray-500 mt-2"> 3 κριτικές · 3.0/5 </div>
        </a>
        <a href="https://poiosmekalese.gr/phone/306900000104" class="phone-tail-card card-flat block bg-white rounded-2xl p-4 group">
          <div class="flex flex-wrap items-center gap-2 mb-2">
            <span class="font-semibold text-gray-900"> +30 690 000 0104 </span>
          </div>
          <div class="phone-tail-card-meta text-xs text-gray-500 "> 1 κριτική </div>
        </a>
        <a class='phone-tail-card card-flat block'
           href='https://poiosmekalese.gr/phone/302100000105' >
          <div class="flex"><span class="font-semibold">+30 21 0000 0105</span>
            <span class="text-sm">Nova</span>
            <span class="phone-tail-badge px-2">Τηλεμάρκετινγκ</span></div>
          <div class="mt-2 phone-tail-card-meta">2 κριτικές</div>
        </a>
        <a href="https://poiosmekalese.gr/phone/306900000106" class="phone-tail-card card-flat block">
          <div class="flex"><span class="font-semibold">+30 690 000 0106</span>
            <span class="phone-tail-badge phone-tail-badge--success">Ασφαλής</span></div>
          <div class="phone-tail-card-meta">5 κριτικές · 4.6/5</div>
        </a>
        <a href="https://poiosmekalese.gr/phone/306900000101" class="phone-tail-card card-flat block">
          <div class="flex"><span class="font-semibold">+30 690 000 0101</span>
            <span class="phone-tail-badge">Ουδέτερη</span></div>
          <div class="phone-tail-card-meta">1 κριτική</div>
        </a>
      </div>
      <nav class="mt-8 flex" aria-label="Σελιδοποίηση πρόσφατων αριθμών">
        <span class="px-4 py-2" aria-current="page">1</span>
        <a href="https://poiosmekalese.gr/phone/recent?page=2" class="px-4 py-2">2</a>
        <a href="https://poiosmekalese.gr/phone/recent?page=2" class="px-4 py-2">Επόμενη</a>
      </nav>
    </section>
  </div></div>
</section>
<section class="prefix-page-section py-8">
  <h2 id="prefix-hub-block-heading">Τηλεφωνικοί κωδικοί με πρόσφατες αναφορές</h2>
  <a href="https://poiosmekalese.gr/phone/306900000199" class="prefix-hub-prefix-card phone-tail-card">
    <span>+30 690 000 0199</span><span class="phone-tail-badge">Επικίνδυνη</span>
    <div class="phone-tail-card-meta">40 κριτικές</div>
  </a>
  <a href="https://poiosmekalese.gr/tilefonikoi-kodikoi/21" class="prefix-page-link block">Πρόθεμα 21</a>
</section>
</body></html>
""".trimIndent()
}
