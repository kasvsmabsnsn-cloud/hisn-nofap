package com.my.newproject;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ContentFilterEngine {

    private static final String BLACKLIST_URL =
            "https://private-d338e-default-rtdb.firebaseio.com/killer_salafi_guard/blacklist.json";
    private static final String NSFW_DOMAINS_ASSET = "nsfw.txt";

    // التطبيقات المحظورة بالكامل بمجرد فتحها
    private static final Set<String> BLOCKED_APPS = new HashSet<String>(Arrays.asList(
            "com.pornhub.app", "com.bangbros.nativevideo", "com.xvideos.android",
            "com.xnxx.mobile", "com.youporn.app", "com.redtube.app",
            "com.livejasmin.chat", "com.stripchat.app", "com.chaturbate.app",
            "com.onlyfans.android", "com.bet365.bet365", "com.parimatch.africa",
            "com.betwinner.app", "com.1xbet.app", "com.melbet.app",
            "com.betway.betwayapp", "com.bwin.sports", "com.888sport",
            "com.unibet.mobile", "com.dafabet.app", "com.pinnacle.sports",
            "com.betano.app", "com.stake.android", "com.fonbet.app",
            "com.williamhill.sports"
    ));

    // استثناءات النظام والكيبورد والمحافظ وInstaPay والـ SMS والاتصال وتطبيقات الشات الخاص وتطبيقات الذكاء الاصطناعي
    private static final Set<String> EXCLUDED_APPS = new HashSet<String>(Arrays.asList(
            // تطبيقات الذكاء الاصطناعي (مستثناة من فحص النصوص لتجنب الإنذارات الكاذبة)
            "com.openai.chatgpt",              // ChatGPT
            "com.google.android.apps.bard",    // Gemini
            "com.anthropic.claude",            // Claude
            "com.deepseek.chat",               // DeepSeek
            "ai.perplexity.app.android",       // Perplexity
            "com.microsoft.copilot",           // Microsoft Copilot
            "com.quora.poe",                   // Poe
            "ai.x.grok",                       // Grok
            "com.meta.ai",                     // Meta AI

            "com.android.systemui",
            "android",
            "com.egyptianbanks.instapay",
            "com.google.android.inputmethod.latin",
            "com.samsung.android.honeyboard",
            "com.touchtype.swiftkey",
            // واتساب وماسنجر وتطبيقات التواصل الخاص (فيسبوك الرئيسي غير مستثنى)
            "com.whatsapp",                     // WhatsApp
            "com.whatsapp.w4b",                 // WhatsApp Business
            "com.facebook.orca",                // Messenger
            "com.facebook.mlite",               // Messenger Lite
            "org.thoughtcrime.securesms",       // Signal
            "im.thebot.messenger",              // Botim
            // تطبيقات المكالمات والاجتماعات والبريد
            "com.google.android.apps.tachyon",  // Google Meet
            "us.zoom.videomeetings",            // Zoom
            "com.microsoft.teams",              // Microsoft Teams
            "com.google.android.gm",            // Gmail
            "com.microsoft.office.outlook",     // Outlook
            // SMS & Messaging
            "com.google.android.apps.messaging",
            "com.samsung.android.messaging",
            "com.android.mms",
            "com.android.messaging",
            "com.miui.mms",
            "com.transsion.mms",
            "com.oppo.mms",
            "com.coloros.mms",
            "com.oneplus.mms",
            "com.vivo.message",
            "com.huawei.message",
            "com.sonyericsson.conversations",
            // Truecaller & Dialer & Contacts
            "com.truecaller",
            "com.android.dialer",
            "com.samsung.android.dialer",
            "com.google.android.dialer",
            "com.android.incallui",
            "com.samsung.android.incallui",
            "com.android.contacts",
            "com.samsung.android.app.contacts",
            "com.google.android.contacts",
            "com.android.server.telecom",
            // تطبيقات الاتصالات المصرية
            "com.emeint.android.myservices",   // Ana Vodafone / Vodafone Cash
            "com.orange.myorange.egypt",        // My Orange Egypt
            "com.orange.myorange",              // My Orange
            "com.etisalat.etisalat",            // My Etisalat / e&
            "com.etisalat.myetisalat",          // My Etisalat
            "com.te.mywe",                      // My WE
            "com.we.mywe",                      // My WE
            // المحافظ الإلكترونية والمدفوعات المصرية
            "com.orange.mobinilandme",          // Orange Cash / Max it
            "com.etisalat.flous",               // Etisalat Cash
            "com.etisalat",                     // My Etisalat
            "com.TE.WEWallet",                  // WE Pay
            "com.emeint.android.mwallet",       // NBE Phone Cash
            "com.emeint.android.mwallet.bm",    // BM Wallet
            "paymob.cib.smartwallet",           // CIB Smart Wallet
            "paymob.bdc.qahera",                // Qahera Cash
            "com.fawry.myfawry"                 // myFawry
    ));

    // القائمة البيضاء الشرعية
    private static final String[] WHITELIST_CONTEXT = {
            "الشيخ", "تفسير", "فقه", "حديث", "سوره", "القران",
            "الحويني", "ابن عثيمين", "ابن باز", "فتوي", "درس ديني", "صحيح البخاري"
    };

    // المستوى 1 (الصريح - شغال في كل التطبيقات المراقَبة)
    private static final String[] STRICT_EXPLICIT_KEYWORDS = {
            // === مواقع ومنصات إباحية عالمية صريحة ===
            "pornhub", "xvideos", "xnxx", "xxnx", "xhamster", "brazzers",
            "redtube", "youporn", "eporner", "spankbang", "tnaflix", "tube8",
            "xtube", "beeg", "txxx", "hclips", "vporn", "drtuber", "nuvid",
            "sunporno", "porntrex", "hqporner", "daftsex", "motherless",
            "efukt", "heavyr", "kaotic", "onlyfans", "fansly", "chaturbate",
            "stripchat", "livejasmin", "bongacams", "cam4", "myfreecams",
            "camsoda", "flirt4free", "imlive", "streamate", "jerkmate",
            "rule34", "rule 34", "r34", "hanime", "hentaihaven", "nhentai",
            "e-hentai", "exhentai", "gelbooru", "danbooru", "fakku", "tsumino",
            "hitomi", "luscious", "nutaku", "bangbros", "naughtyamerica",
            "realitykings", "mofos", "teamskeet", "blacked", "tushy", "vixen",
            "brazzer", "evilangel", "digitalplayground", "wickedpictures",
            "twistys", "fakehub", "fapello", "coomer", "kemono", "erome",
            "bunkr", "cyberdrop", "simpcity", "thothub", "dirtyship", "youjizz",
            "pornone", "porndoe", "porntube", "porn300", "pornhat", "pornhd",
            "pornhd3x", "pornktube", "pornzog", "porndig", "pornrox", "porngo",
            "pornmz", "pornvibe", "gotporn", "anyporn", "okxxx", "tubepornclassic",
            "vjav", "upornia", "hdzog", "voyeurhit", "hotmovs",
            "iceporn", "alphaporno", "fuq", "fux", "alohatube", "empflix",
            "fapvid", "faphouse", "fapster", "fapnado", "xfreehd", "xfantazy",
            "xozilla", "xhopen", "xmoviesforyou", "xxxbunker", "xxxfiles",
            "xxxdan", "xxxymovies", "sexvid", "sexu", "sextube", "sexcom",
            "slutload", "keezmovies", "extremetube", "megasesso", "thumbzilla",
            "anysex", "perfectgirls", "pichunter", "kindgirls", "babesource",
            "metart", "hegre", "nubiles", "nubilefilms", "joymii", "femjoy",
            "sexart", "xart", "wowgirls", "alsscan", "ftvgirls", "scoreland",

            // === مواقع صينية ويابانية وآسيوية إباحية شهيرة (Chinese / JAV / Asian) ===
            "91porn", "91porny", "91cg", "caoliu", "t66y", "sis001", "sehuatang",
            "javhd", "javbus", "javlibrary", "javdb", "javmost", "javdoe",
            "javfree", "javguru", "javgg", "javhihi", "javseen", "javfinder",
            "missav", "supjav", "jable", "avgle", "av01", "avtb", "avple",
            "avjoy", "avday", "avlang", "av6k", "avbebe", "madou", "mdtv",
            "swaglive", "51cg", "51吃瓜", "色情", "成人视频", "黄片", "毛片",
            "日本av", "无码", "中文字幕", "偷拍", "自拍偷拍", "国产av", "麻豆传媒",
            "porn5f", "netflav", "thisav", "bestjavporn", "watchjavonline",
            "hpjav", "javcl", "javmix", "javtiful", "javtrailers", "dmmr18",
            "r18", "caribbeancom", "tokyo-hot", "tokyohot", "1pondo", "heyzo",
            "pacopacomama", "muramura", "10musume", "fc2ppv", "sodcreate",
            "s1s1s1", "ideapocket", "moodyz", "prestigeav", "kawaiikawaii",

            // === كلمات إنجليزية وروسية صريحة + هنتاي وكرتون (مهم لتليجرام) ===
            "porno", "prono", "p0rn", "p0rno", "pronhub", "xnxxcom", "xvideoscom",
            "hentai", "hentai anime", "hentai manga", "cartoon porn", "anime porn",
            "хентіх", "хентай", "порно", "порнуха", "сексвидео",
            "blowjob", "handjob", "footjob", "titjob", "rimjob", "boobjob",
            "creampie", "cumshot", "gangbang", "threesome", "foursome",
            "bukkake", "deepthroat", "facefuck", "milf", "gilf", "pawg",
            "shemale", "ladyboy", "femdom", "bdsm", "cuckold", "incest",
            "stepmom", "stepsis", "stepbrother", "stepdaughter", "fapping",
            "masturbate", "masturbation", "dildo", "vibrator", "fleshlight",
            "buttplug", "orgasm", "squirt", "squirting", "cunnilingus",
            "fellatio", "nsfw", "nudes", "leaked nudes", "sex tape", "sextape",
            "camgirl", "camwhore", "escort", "callgirl", "mom4k", "cum4k",
            "nn hub", "nnhub", "jizz", "spunk", "cocksucker", "motherfucker",
            "pornstar", "pornstars", "pornvideos", "pornpics", "porngifs",
            "sexvideos", "sexpics", "sexcam", "livecam", "adultvideo",
            "adultvideos", "hardcoreporn", "softcore", "erotica", "eroticvideo",

            // === كلمات عربية ومصرية صريحة وشائعة في البحث والتيليجرام ===
            "سكس", "س ك س", "سكس عربي", "سكس مصري", "سكس خليجي", "سكس مغربي",
            "سكس تونسي", "سكس جزائري", "سكس سوري", "سكس لبناني", "سكس عراقي",
            "سكس سعودي", "سكس اجنبي", "سكس مترجم", "سكس محارم", "سكس امهات",
            "سكس اخوات", "سكس بنات", "سكس شواذ", "سكس سحاق",
            // كرتون وأنيمي وهنتاي (مخصص لبحث تليجرام والمتصفح)
            "سكس كرتون", "سكس كرتوني", "كرتون سكس", "سكس انمي", "انمي سكس",
            "سكس هنتاي", "هنتاي", "هانتاي", "انمي هنتاي", "افلام هنتاي",
            "صور هنتاي", "قصص هنتاي", "مانجا هنتاي", "مانجا سكس", "كرتون اباحي",
            "انمي اباحي", "مواقع كارتون اباحيه",
            "سكس نار", "سكس جديد", "سكس حصري",
            "سكس بلدي", "سكس فلاحي", "سكس صعيدي", "سكس طلاب", "سكس جامعات",
            "افلام سكس", "مقاطع سكس", "فيديوهات سكس", "صور سكس", "قصص سكس",
            "بورن", "بورنو", "افلام بورنو", "افلام اباحية", "مواقع اباحية",
            "مقاطع اباحية", "فيديوهات اباحية",
            "نودز", "نودز مصري", "نودز عربي", "نودز بنات", "نودز اندر ايدج",
            "اندر ايدج", "اندرايدج", "تسريبات نودز", "فضائح نودز", "نودز تليجرام",
            "نسوانجي", "عرب نار", "سكس العرب", "عرب سكس", "زباوي", "زباوى",
            "سكس مصرى", "افلام سكس مصرى", "مقاطع سكس مصرى", "سكس عربى",
            "شرموطة", "شرموطه", "شراميط", "قحبة", "قحبه", "قحاب", "لبوة", "لبوه",
            "متناكة", "متناكه", "متناك", "منيوك", "منيوكة", "منيوكه",
            "نيك", "نيك طيز", "نيك كس", "نيك خلفي", "نيك جماعي", "نيك محارم",
            "نيك مصري", "نيك عربي", "نيك بنات", "نيك عنيف", "نيك ساخن",
            "مص زب", "لحس كس", "رضع بزاز", "بزاز", "طيز", "كسها", "زبه",
            "مقاطع ساخنة", "افلام للكبار فقط", "للكبار فقط 18", "دلع بنات",
            "هيجان", "هيجانة", "هيجانه", "ممحونة", "ممحونه", "ممحون",
            "ديوث", "دياثة", "دياثه", "عنتيل", "عناتيل", "سحاقيات",
            "شيميل", "لواط", "سحاق",
            "جلخ", "ضرب عشرة", "ضرب عشره", "افلام اباحيه", "مواقع اباحيه"
    };

    // المستوى 2 (الموسّع - شغال في المتصفحات وتليجرام فقط + قائمة Firebase)
    private static final String[] BROWSER_EXTENDED_KEYWORDS = {
            "sex", "porn", "افلام ممنوعة", "افلام منعشة", "اغتصاب جنسي",
            "cum girl", "bbc pie", "liss va", "hot girl", "naked girl",
            "nude girl", "adult site", "free porn", "watch porn",
            "ecchi", "doujinshi", "ahegao", "oppai", "loli hentai"
    };

    // القاعدة السياقية الذكية:
    // تفحص الكلمتين معاً فقط لمنع الإنذارات الكاذبة
    private static final Pattern CONTEXTUAL_ADULT_PATTERN = Pattern.compile(
            "(?<!\\p{L})(?:" +
            "(?:xxx|x\\s*x\\s*x)\\s+(?:porn|porno|prono|sex|video|videos|movie|movies|tube|hd|hot|girls|girl|arab|egypt|chinese|jav|عربي|مصري|سكس|افلام|مقاطع|فيديو|بنات|نار|كبار)" +
            "|(?:porn|porno|prono|sex|video|videos|movie|movies|tube|hd|hot|girls|girl|arab|egypt|chinese|jav|عربي|مصري|سكس|افلام|مقاطع|فيديو|بنات|نار|كبار)\\s+(?:xxx|x\\s*x\\s*x)" +
            "|(?:ass|tits|boobs|pussy|dick|cock|nude|naked|horny|sexy)\\s+(?:girls|girl|video|videos|pic|pics|hot|arab|egypt|live|cam|bot|channel)" +
            "|(?:hot|sexy|naked|nude|horny)\\s+(?:ass|tits|boobs|pussy|prono|porno|porn|sex)" +
            "|(?:ملط|عاري|عاريه|عارية|فضايح|فضائح)\\s+(?:بنات|نسوان|ستات|صور|فيديو|فيديوهات|مقاطع|سكس|مصريه|مصرية|عربيه|عربية)" +
            "|(?:بنات|نسوان|ستات|صور|فيديو|فيديوهات|مقاطع)\\s+(?:ملط|عاري|عاريه|عارية)" +
            "|🔞.*[🍑🍆💦]|[🍑🍆💦].*🔞" +
            ")(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    );

    private static final Pattern STRICT_PATTERN =
            buildStrictPattern(Arrays.asList(STRICT_EXPLICIT_KEYWORDS));

    private static volatile Pattern DYNAMIC_EXTENDED_PATTERN =
            buildStrictPattern(mergeLists(STRICT_EXPLICIT_KEYWORDS, BROWSER_EXTENDED_KEYWORDS));

    private static final Set<String> BLOCKED_DOMAINS =
            Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Pattern DOMAIN_CANDIDATE_PATTERN =
            Pattern.compile("(?:[a-z0-9-]+\\.)+[a-z]{2,}", Pattern.CASE_INSENSITIVE);
    private static volatile boolean isDomainsLoading = false;
    private static volatile boolean isDomainsLoaded = false;

    public static boolean isBlockedApp(String pkg) {
        return pkg != null && BLOCKED_APPS.contains(pkg);
    }

    public static boolean isSmsOrDialerPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.equals("com.truecaller")
                || p.startsWith("com.truecaller.")
                || p.endsWith(".mms")
                || p.endsWith(".sms")
                || p.endsWith(".messaging")
                || p.endsWith(".dialer")
                || p.endsWith(".incallui")
                || p.endsWith(".contacts")
                || p.endsWith(".telecom");
    }

    public static boolean isExcludedApp(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return EXCLUDED_APPS.contains(pkg) || isSmsOrDialerPackage(pkg);
    }

    public static boolean isTelegramPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("telegram")
                || p.equals("org.thunderdog.challegram")
                || p.contains("nekogram")
                || p.contains("plus.messenger");
    }

    public static boolean isBrowserPackage(String pkg) {
        if (pkg == null) return false;
        String p = pkg.toLowerCase(Locale.ROOT);
        return p.contains("chrome")
                || p.contains("browser")
                || p.contains("phoenix")
                || p.contains("firefox")
                || p.contains("opera")
                || p.contains("edge")
                || p.contains("brave")
                || p.contains("duckduckgo")
                || p.contains("ucmobile")
                || p.contains("sbrowser")
                || p.contains("yandex")
                || p.contains("vivaldi")
                || p.contains("via")
                || p.contains("kiwi");
    }

    private static boolean useExtendedFilter(String pkg) {
        return isBrowserPackage(pkg) || isTelegramPackage(pkg);
    }

    public static void ensureDomainBlacklistLoaded(final Context ctx) {
        if (ctx == null || isDomainsLoaded || isDomainsLoading) return;
        isDomainsLoading = true;
        final Context appCtx = ctx.getApplicationContext();

        new Thread(new Runnable() {
            @Override
            public void run() {
                BufferedReader reader = null;
                try {
                    InputStream is = appCtx.getAssets().open(NSFW_DOMAINS_ASSET);
                    reader = new BufferedReader(new InputStreamReader(is, "UTF-8"), 32768);
                    String line;
                    while ((line = reader.readLine()) != null) {
                        String domain = parseAdblockDomainLine(line);
                        if (domain != null) {
                            BLOCKED_DOMAINS.add(domain);
                        }
                    }
                    isDomainsLoaded = true;
                } catch (Exception ignored) {
                } finally {
                    isDomainsLoading = false;
                    if (reader != null) {
                        try {
                            reader.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        }).start();
    }

    private static String parseAdblockDomainLine(String rawLine) {
        if (rawLine == null) return null;
        String s = rawLine.trim();
        if (s.isEmpty() || s.startsWith("!") || s.startsWith("[") || s.startsWith("#")) {
            return null;
        }
        if (s.startsWith("||")) {
            s = s.substring(2);
        }
        int caretIdx = s.indexOf('^');
        if (caretIdx >= 0) {
            s = s.substring(0, caretIdx);
        }
        s = s.trim().toLowerCase(Locale.ROOT);
        while (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s.contains(".") ? s : null;
    }

    public static String findBlockedDomain(String rawText) {
        if (rawText == null || rawText.isEmpty() || BLOCKED_DOMAINS.isEmpty()) {
            return null;
        }
        Matcher matcher = DOMAIN_CANDIDATE_PATTERN.matcher(rawText.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String host = matcher.group();
            while (host != null && host.contains(".")) {
                if (BLOCKED_DOMAINS.contains(host)) {
                    return host;
                }
                int dotIdx = host.indexOf('.');
                host = (dotIdx > 0 && dotIdx < host.length() - 1) ? host.substring(dotIdx + 1) : null;
            }
        }
        return null;
    }

    // فك تشفير الحروف اللاتينية (مثل P0RNO -> porno و Asss -> ass) دون المساس بالأرقام العادية
    public static String deobfuscateLatin(String text) {
        if (text == null || text.isEmpty()) return "";
        String s = text.toLowerCase(Locale.ROOT);
        s = s.replaceAll("(?<=[a-z])0(?=[a-z])|(?<=[a-z])0$|^0(?=[a-z])", "o");
        s = s.replaceAll("(?<=[a-z])1(?=[a-z])", "i");
        s = s.replaceAll("(?<=[a-z])3(?=[a-z])", "e");
        s = s.replaceAll("(?<=[a-z])@(?=[a-z])", "a");
        s = s.replaceAll("([a-z])\\1{2,}", "$1$1");
        return s;
    }

    public static String normalizeTextStatic(String text) {
        if (text == null) return "";
        text = deobfuscateLatin(text);
        text = text.replaceAll("[ًٌٍَُِّْـ]", "");
        text = text.replaceAll("[أإآ]", "ا");
        text = text.replace("ة", "ه");
        text = text.replace("ى", "ي");
        text = text.replaceAll("[^\\p{L}\\p{N}\\s]", " ");
        return text.replaceAll("\\s+", " ").trim();
    }

    public static boolean isSafeReligiousContext(String normalizedText) {
        for (String safeWord : WHITELIST_CONTEXT) {
            if (normalizedText.contains(normalizeTextStatic(safeWord))) {
                return true;
            }
        }
        return false;
    }

    private static String findContextualViolation(String rawText) {
        if (rawText == null || rawText.isEmpty()) return null;
        String prepared = deobfuscateLatin(rawText);
        Matcher m = CONTEXTUAL_ADULT_PATTERN.matcher(prepared);
        if (m.find()) {
            return m.group();
        }
        return null;
    }

    public static String findTypedViolation(String rawText, String packageName) {
        if (isExcludedApp(packageName)) return null;

        String domainMatch = findBlockedDomain(rawText);
        if (domainMatch != null) {
            return domainMatch;
        }

        String contextualMatch = findContextualViolation(rawText);
        if (contextualMatch != null) {
            return contextualMatch;
        }

        String typedText = normalizeTextStatic(rawText);
        if (typedText.isEmpty()) return null;

        Pattern activePattern = useExtendedFilter(packageName)
                ? DYNAMIC_EXTENDED_PATTERN
                : STRICT_PATTERN;

        Matcher matcher = activePattern.matcher(typedText);
        if (matcher.find()) {
            return matcher.group();
        }
        return null;
    }

        private static boolean isRecoveryOrReligiousContext(String text) {
        if (text == null || text.isEmpty()) return false;
        String[] safeCtx = {"واعي", "التعافي", "تعافي", "عافاني", "الإدمان", "الادمان", "توبة", "التوبة", "استغفار", "غض البصر", "علاج الإدمان", "أقلعت", "اقلعت", "بطلت", "انتكاسة", "الانتكاسة"};
        for (String w : safeCtx) {
            if (text.contains(w)) return true;
        }
        return false;
    }

    public static String findScreenViolation(String rawText, String topPackage) {
        if (!isBrowserPackage(topPackage) && isRecoveryOrReligiousContext(rawText)) return null;
        if (isExcludedApp(topPackage)) return null;

        // 1. الدومينات المحظورة: حظر فوري بدون استشارة القاضي
        String domainMatch = findBlockedDomain(rawText);
        if (domainMatch != null) {
            return domainMatch;
        }

        // 2. القواعد السياقية الصريحة: حظر فوري بدون استشارة القاضي
        String contextualMatch = findContextualViolation(rawText);
        if (contextualMatch != null) {
            return contextualMatch;
        }

        String screenText = normalizeTextStatic(rawText);
        if (screenText.isEmpty()) return null;

        // 3. الحارس السريع (القوائم)
        Pattern targetPattern = (isSafeReligiousContext(screenText) || !useExtendedFilter(topPackage))
                ? STRICT_PATTERN
                : DYNAMIC_EXTENDED_PATTERN;

        Matcher matcher = targetPattern.matcher(screenText);
        if (!matcher.find()) {
            return null;
        }

        String candidate = matcher.group();

        // 4. القاضي السياقي (AI): يشتغل فقط لما الحارس يمسك كلمة على الشاشة
        // لو السياق توعوي/علمي/ديني آمن (أقل من العتبة) -> نلغي الإنذار الكاذب
        if (TextContextJudge.predictRisk(null, rawText) < TextContextJudge.getThreshold()) {
            return null;
        }

        return candidate;
    }

    public static void loadCachedRemoteBlacklist(Context ctx) {
        ensureDomainBlacklistLoaded(ctx);
        try {
            SharedPreferences prefs = ctx.getSharedPreferences("killer_control", Context.MODE_PRIVATE);
            String cachedJson = prefs.getString("remote_blacklist_json", "");
            applyRemoteBlacklistJson(cachedJson);
        } catch (Exception ignored) {
        }
    }

    public static void syncRemoteBlacklist(final Context ctx) {
        ensureDomainBlacklistLoaded(ctx);
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    URL url = new URL(BLACKLIST_URL);
                    conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("GET");
                    conn.setConnectTimeout(5000);
                    conn.setReadTimeout(5000);

                    if (conn.getResponseCode() == 200) {
                        BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = reader.readLine()) != null) {
                            sb.append(line);
                        }
                        reader.close();

                        String jsonStr = sb.toString().trim();
                        SharedPreferences prefs = ctx.getSharedPreferences("killer_control", Context.MODE_PRIVATE);
                        String oldJson = prefs.getString("remote_blacklist_json", "");

                        if (jsonStr.isEmpty() || jsonStr.equals("null") || jsonStr.equals("[]")) {
                            if (!oldJson.isEmpty()) {
                                prefs.edit().putString("remote_blacklist_json", "").commit();
                                applyRemoteBlacklistJson("");
                            }
                        } else if (!jsonStr.equals(oldJson)) {
                            prefs.edit().putString("remote_blacklist_json", jsonStr).commit();
                            applyRemoteBlacklistJson(jsonStr);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
        }).start();
    }

    private static void applyRemoteBlacklistJson(String jsonStr) {
        try {
            List<String> merged = mergeLists(STRICT_EXPLICIT_KEYWORDS, BROWSER_EXTENDED_KEYWORDS);
            if (jsonStr != null && !jsonStr.isEmpty() && !jsonStr.equals("null")) {
                if (jsonStr.startsWith("[")) {
                    JSONArray arr = new JSONArray(jsonStr);
                    for (int i = 0; i < arr.length(); i++) {
                        String w = arr.optString(i, "").trim();
                        if (!w.isEmpty()) merged.add(w);
                    }
                } else {
                    String clean = jsonStr.replace("\"", "");
                    String[] parts = clean.split(",");
                    for (String p : parts) {
                        String w = p.trim();
                        if (!w.isEmpty()) merged.add(w);
                    }
                }
            }
            DYNAMIC_EXTENDED_PATTERN = buildStrictPattern(merged);
        } catch (Exception ignored) {
        }
    }

    private static List<String> mergeLists(String[] a, String[] b) {
        List<String> list = new ArrayList<String>(Arrays.asList(a));
        list.addAll(Arrays.asList(b));
        return list;
    }

    private static Pattern buildStrictPattern(List<String> list) {
        StringBuilder sb = new StringBuilder();
        sb.append("(?<!\\p{L})(?:");
        boolean first = true;
        for (String word : list) {
            String cleanWord = normalizeTextStatic(word);
            if (!cleanWord.isEmpty()) {
                if (!first) sb.append("|");
                sb.append(Pattern.quote(cleanWord));
                first = false;
            }
        }
        sb.append(")(?!\\p{L})");
        return Pattern.compile(sb.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
