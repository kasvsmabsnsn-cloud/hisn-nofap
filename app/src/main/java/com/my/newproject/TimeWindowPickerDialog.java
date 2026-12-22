package com.my.newproject;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.TextView;

import java.util.Locale;

public final class TimeWindowPickerDialog {

    public interface OnWindowSelectedListener {
        /**
         * @param startHour24 ساعة البداية بنظام 24 (0..23)
         * @param startMin    دقيقة البداية (0..59)
         * @param endHour24   ساعة النهاية بنظام 24 (0..23)
         * @param endMin      دقيقة النهاية (0..59)
         * @param summaryText النص المترجم الجاهز للعرض
         */
        void onSelected(int startHour24, int startMin, int endHour24, int endMin, String summaryText);
    }

    private static final String[] MINUTE_DISPLAY = {
            "00", "05", "10", "15", "20", "25",
            "30", "35", "40", "45", "50", "55"
    };
    private static final String[] PERIOD_DISPLAY = {"ص", "م"};

    private TimeWindowPickerDialog() {}

    public static void show(final Context context,
                            final String appDisplayName,
                            int initStartHour24,
                            int initStartMin,
                            int initEndHour24,
                            int initEndMin,
                            final OnWindowSelectedListener listener) {

        final Typeface fontBold = loadFont(context, "tajawal_bold.ttf", Typeface.DEFAULT_BOLD);
        final Typeface fontReg = loadFont(context, "tajawal_regular.ttf", Typeface.DEFAULT);

        final int[] startH = {clamp(initStartHour24, 0, 23)};
        final int[] startM = {roundToFive(initStartMin)};
        final int[] endH = {clamp(initEndHour24, 0, 23)};
        final int[] endM = {roundToFive(initEndMin)};
        final boolean[] editingStart = {true};

        final Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        // الحاوية الرئيسية (خلفية سوداء عميقة بنفس روح شاشة الساعة)
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(context, 20), dp(context, 22), dp(context, 20), dp(context, 20));
        GradientDrawable rootBg = new GradientDrawable();
        rootBg.setColor(Color.parseColor("#0B0C10"));
        rootBg.setStroke(dp(context, 1), Color.parseColor("#1F2230"));
        rootBg.setCornerRadius(dp(context, 26));
        root.setBackground(rootBg);

        // 1. العنوان
        TextView titleTv = new TextView(context);
        titleTv.setText("تحديد وقت استخدام " + appDisplayName);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(18);
        titleTv.setTypeface(fontBold);
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setPadding(0, 0, 0, dp(context, 16));
        root.addView(titleTv);

        // 2. تبويبي (من الساعة | إلى الساعة)
        LinearLayout tabsRow = new LinearLayout(context);
        tabsRow.setOrientation(LinearLayout.HORIZONTAL);
        tabsRow.setGravity(Gravity.CENTER);
        tabsRow.setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4));
        GradientDrawable tabsBg = new GradientDrawable();
        tabsBg.setColor(Color.parseColor("#171922"));
        tabsBg.setCornerRadius(dp(context, 22));
        tabsRow.setBackground(tabsBg);

        final TextView tabStart = createTabPill(context, "من الساعة", fontBold);
        final TextView tabEnd = createTabPill(context, "إلى الساعة", fontBold);

        LinearLayout.LayoutParams tabLp = new LinearLayout.LayoutParams(0, dp(context, 40), 1f);
        tabsRow.addView(tabStart, tabLp);
        tabsRow.addView(tabEnd, tabLp);

        LinearLayout.LayoutParams tabsRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsRowLp.setMargins(0, 0, 0, dp(context, 14));
        root.addView(tabsRow, tabsRowLp);

        // 3. عناوين الأعمدة (ساعة | دقيقة | الفترة)
        LinearLayout headersRow = new LinearLayout(context);
        headersRow.setOrientation(LinearLayout.HORIZONTAL);
        headersRow.setGravity(Gravity.CENTER);
        headersRow.setPadding(0, 0, 0, dp(context, 4));
        headersRow.addView(createColHeader(context, "الفترة", fontReg), new LinearLayout.LayoutParams(0, -2, 1f));
        headersRow.addView(createColHeader(context, "دقائق", fontReg), new LinearLayout.LayoutParams(0, -2, 1f));
        headersRow.addView(createColHeader(context, "ساعات", fontReg), new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(headersRow, new LinearLayout.LayoutParams(-1, -2));

        // 4. عجلات الوقت (Wheel Pickers)
        LinearLayout wheelsRow = new LinearLayout(context);
        wheelsRow.setOrientation(LinearLayout.HORIZONTAL);
        wheelsRow.setGravity(Gravity.CENTER);

        final NumberPicker periodPicker = createStyledPicker(context);
        periodPicker.setMinValue(0);
        periodPicker.setMaxValue(1);
        periodPicker.setDisplayedValues(PERIOD_DISPLAY);
        periodPicker.setWrapSelectorWheel(false);

        final NumberPicker minPicker = createStyledPicker(context);
        minPicker.setMinValue(0);
        minPicker.setMaxValue(MINUTE_DISPLAY.length - 1);
        minPicker.setDisplayedValues(MINUTE_DISPLAY);
        minPicker.setWrapSelectorWheel(true);

        final NumberPicker hourPicker = createStyledPicker(context);
        hourPicker.setMinValue(1);
        hourPicker.setMaxValue(12);
        hourPicker.setWrapSelectorWheel(true);

        TextView colon = new TextView(context);
        colon.setText(":");
        colon.setTextColor(Color.WHITE);
        colon.setTextSize(30);
        colon.setTypeface(fontBold);
        colon.setGravity(Gravity.CENTER);
        colon.setPadding(dp(context, 4), 0, dp(context, 4), 0);

        wheelsRow.addView(periodPicker, new LinearLayout.LayoutParams(0, dp(context, 155), 0.9f));
        wheelsRow.addView(minPicker, new LinearLayout.LayoutParams(0, dp(context, 155), 1f));
        wheelsRow.addView(colon, new LinearLayout.LayoutParams(-2, -2));
        wheelsRow.addView(hourPicker, new LinearLayout.LayoutParams(0, dp(context, 155), 1f));
        root.addView(wheelsRow, new LinearLayout.LayoutParams(-1, -2));

        // 5. أزرار اختصارات سريعة (نفس فكرة الـ Pills في الصورة)
        LinearLayout presetsRow = new LinearLayout(context);
        presetsRow.setOrientation(LinearLayout.HORIZONTAL);
        presetsRow.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams presetsLp = new LinearLayout.LayoutParams(-1, -2);
        presetsLp.setMargins(0, dp(context, 10), 0, dp(context, 14));

        TextView preset1 = createPresetPill(context, "9 ص - 4 ع", fontReg);
        TextView preset2 = createPresetPill(context, "6 م - 9 م", fontReg);
        TextView preset3 = createPresetPill(context, "8 م - 10 م", fontReg);

        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(0, dp(context, 36), 1f);
        pillLp.setMargins(dp(context, 4), 0, dp(context, 4), 0);
        presetsRow.addView(preset1, pillLp);
        presetsRow.addView(preset2, pillLp);
        presetsRow.addView(preset3, pillLp);
        root.addView(presetsRow, presetsLp);

        // 6. البوكس المترجم الحي (Live Translated Summary Box)
        LinearLayout summaryBox = new LinearLayout(context);
        summaryBox.setOrientation(LinearLayout.VERTICAL);
        summaryBox.setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12));
        GradientDrawable sumBg = new GradientDrawable();
        sumBg.setColor(Color.parseColor("#141826"));
        sumBg.setStroke(dp(context, 1), Color.parseColor("#2B324D"));
        sumBg.setCornerRadius(dp(context, 16));
        summaryBox.setBackground(sumBg);

        final TextView summaryTv = new TextView(context);
        summaryTv.setTextColor(Color.parseColor("#E5E7EB"));
        summaryTv.setTextSize(14);
        summaryTv.setTypeface(fontBold);
        summaryTv.setGravity(Gravity.CENTER);
        summaryTv.setLineSpacing(dp(context, 4), 1.0f);
        summaryBox.addView(summaryTv);

        LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(-1, -2);
        sumLp.setMargins(0, 0, 0, dp(context, 18));
        root.addView(summaryBox, sumLp);

        // 7. زر التأكيد الدائري/العريض (بنفس اللون البنفسجي الهادئ في الصورة)
        TextView saveBtn = new TextView(context);
        saveBtn.setText("حفظ الوقت");
        saveBtn.setTextColor(Color.WHITE);
        saveBtn.setTextSize(16);
        saveBtn.setTypeface(fontBold);
        saveBtn.setGravity(Gravity.CENTER);
        GradientDrawable saveBg = new GradientDrawable();
        saveBg.setColor(Color.parseColor("#474478"));
        saveBg.setCornerRadius(dp(context, 24));
        saveBtn.setBackground(saveBg);
        root.addView(saveBtn, new LinearLayout.LayoutParams(dp(context, 180), dp(context, 48)));

        // --- منطق التحديث الحي للعجلات والملخص ---
        final Runnable updateSummaryAndTabs = new Runnable() {
            @Override
            public void run() {
                styleTab(context, tabStart, editingStart[0]);
                styleTab(context, tabEnd, !editingStart[0]);

                String text = buildTranslatedSummary(appDisplayName, startH[0], startM[0], endH[0], endM[0]);
                summaryTv.setText(text);
            }
        };

        final Runnable loadCurrentToWheels = new Runnable() {
            @Override
            public void run() {
                int h24 = editingStart[0] ? startH[0] : endH[0];
                int m = editingStart[0] ? startM[0] : endM[0];
                boolean isPm = (h24 >= 12);
                int h12 = h24 % 12;
                if (h12 == 0) h12 = 12;

                hourPicker.setValue(h12);
                minPicker.setValue(m / 5);
                periodPicker.setValue(isPm ? 1 : 0);
                updateSummaryAndTabs.run();
            }
        };

        NumberPicker.OnValueChangeListener wheelListener = new NumberPicker.OnValueChangeListener() {
            @Override
            public void onValueChange(NumberPicker picker, int oldVal, int newVal) {
                int h12 = hourPicker.getValue();
                int m = minPicker.getValue() * 5;
                boolean isPm = (periodPicker.getValue() == 1);
                int h24 = (h12 % 12) + (isPm ? 12 : 0);

                if (editingStart[0]) {
                    startH[0] = h24;
                    startM[0] = m;
                } else {
                    endH[0] = h24;
                    endM[0] = m;
                }
                updateSummaryAndTabs.run();
            }
        };

        hourPicker.setOnValueChangedListener(wheelListener);
        minPicker.setOnValueChangedListener(wheelListener);
        periodPicker.setOnValueChangedListener(wheelListener);

        tabStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                editingStart[0] = true;
                loadCurrentToWheels.run();
            }
        });

        tabEnd.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                editingStart[0] = false;
                loadCurrentToWheels.run();
            }
        });

        preset1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startH[0] = 9; startM[0] = 0; endH[0] = 16; endM[0] = 0;
                loadCurrentToWheels.run();
            }
        });
        preset2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startH[0] = 18; startM[0] = 0; endH[0] = 21; endM[0] = 0;
                loadCurrentToWheels.run();
            }
        });
        preset3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startH[0] = 20; startM[0] = 0; endH[0] = 22; endM[0] = 0;
                loadCurrentToWheels.run();
            }
        });

        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String summary = buildTranslatedSummary(appDisplayName, startH[0], startM[0], endH[0], endM[0]);
                dialog.dismiss();
                if (listener != null) {
                    listener.onSelected(startH[0], startM[0], endH[0], endM[0], summary);
                }
            }
        });

        loadCurrentToWheels.run();

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.92f);
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    // ============================================================
    // مترجم الوقت للعامية المصرية الطبيعية + حساب المدة
    // ============================================================

    public static String buildTranslatedSummary(String appName, int sH, int sM, int eH, int eM) {
        String startStr = formatNaturalArabicTime(sH, sM);
        String endStr = formatNaturalArabicTime(eH, eM);

        int startTotal = sH * 60 + sM;
        int endTotal = eH * 60 + eM;
        int diff = endTotal - startTotal;
        if (diff <= 0) {
            diff += 24 * 60; // دعم الأوقات التي تعبر منتصف الليل
        }

        int hrs = diff / 60;
        int mins = diff % 60;
        String durStr;
        if (hrs > 0 && mins > 0) {
            durStr = hrs + " س و " + mins + " د";
        } else if (hrs > 0) {
            durStr = (hrs == 1) ? "ساعة واحدة" : (hrs == 2 ? "ساعتين" : hrs + " ساعات");
        } else {
            durStr = mins + " دقيقة";
        }

        return "أنت دلوقتي حددت " + appName + "\nمن " + startStr + " لـ " + endStr + "\n(المدة المسموحة: " + durStr + ")";
    }

    public static String formatNaturalArabicTime(int hour24, int min) {
        int h12 = hour24 % 12;
        if (h12 == 0) h12 = 12;

        String timeNum = (min == 0)
                ? String.valueOf(h12)
                : String.format(Locale.US, "%d:%02d", h12, min);

        String period;
        if (hour24 >= 0 && hour24 <= 4) {
            period = "الفجر";
        } else if (hour24 >= 5 && hour24 <= 11) {
            period = "الصبح";
        } else if (hour24 >= 12 && hour24 <= 14) {
            period = "الضهر";
        } else if (hour24 >= 15 && hour24 <= 17) {
            period = "العصر";
        } else if (hour24 == 18) {
            period = "المغرب";
        } else {
            period = "بالليل";
        }
        return timeNum + " " + period;
    }

    // ============================================================
    // Helpers
    // ============================================================

    private static NumberPicker createStyledPicker(Context ctx) {
        NumberPicker np = new NumberPicker(ctx);
        np.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            np.setTextColor(Color.WHITE);
            np.setTextSize(dp(ctx, 26));
            np.setSelectionDividerHeight(0);
        }
        return np;
    }

    private static TextView createColHeader(Context ctx, String text, Typeface tf) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#8B90A0"));
        tv.setTextSize(12);
        tv.setTypeface(tf);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private static TextView createTabPill(Context ctx, String text, Typeface tf) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTypeface(tf);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    private static void styleTab(Context ctx, TextView tv, boolean active) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(ctx, 18));
        bg.setColor(active ? Color.parseColor("#393B52") : Color.TRANSPARENT);
        tv.setBackground(bg);
        tv.setTextColor(active ? Color.WHITE : Color.parseColor("#8B90A0"));
    }

    private static TextView createPresetPill(Context ctx, String text, Typeface tf) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#D1D5DB"));
        tv.setTextSize(12);
        tv.setTypeface(tf);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1D1F2A"));
        bg.setCornerRadius(dp(ctx, 18));
        tv.setBackground(bg);
        return tv;
    }

    private static Typeface loadFont(Context ctx, String name, Typeface fallback) {
        try {
            return Typeface.createFromAsset(ctx.getAssets(), name);
        } catch (Exception ignored) {
            return fallback;
        }
    }

    private static int dp(Context ctx, int val) {
        return Math.round(val * ctx.getResources().getDisplayMetrics().density);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int roundToFive(int min) {
        int m = clamp(min, 0, 55);
        return (m / 5) * 5;
    }
}
