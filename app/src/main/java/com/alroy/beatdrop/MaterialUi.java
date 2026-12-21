package com.alroy.beatdrop;

import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.color.MaterialColors;

final class MaterialUi {
    private MaterialUi() {}
    static int dp(Context c,int value) { return Math.round(value*c.getResources().getDisplayMetrics().density); }
    static LinearLayout column(Context c) {
        LinearLayout v=new LinearLayout(c); v.setOrientation(LinearLayout.VERTICAL); return v;
    }
    static MaterialCardView card(Context c) {
        MaterialCardView card=new MaterialCardView(c);
        card.setRadius(dp(c,20)); card.setCardElevation(0);
        card.setStrokeWidth(dp(c,1));
        card.setStrokeColor(MaterialColors.getColor(card,com.google.android.material.R.attr.colorOutlineVariant));
        card.setCardBackgroundColor(MaterialColors.getColor(card,com.google.android.material.R.attr.colorSurfaceContainerLow));
        return card;
    }
    static LinearLayout section(LinearLayout parent,int title) {
        Context c=parent.getContext(); MaterialCardView card=card(c);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2); p.bottomMargin=dp(c,12);
        parent.addView(card,p); LinearLayout body=column(c);
        int pad=dp(c,16); body.setPadding(pad,pad,pad,pad); card.addView(body);
        if(title!=0) { TextView text=new TextView(c); text.setText(title);
            text.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
            LinearLayout.LayoutParams titleParams=new LinearLayout.LayoutParams(-1,-2);
            titleParams.bottomMargin=dp(c,8);body.addView(text,titleParams); }
        return body;
    }
    static LinearLayout.LayoutParams spaced(Context c,int top) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(c,top);return p;
    }
    static void header(TextView view) {
        view.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_HeadlineSmall);
    }
    static void secondary(TextView view) {
        view.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium);
        view.setTextColor(MaterialColors.getColor(view,com.google.android.material.R.attr.colorOnSurfaceVariant));
    }
    static void weighted(LinearLayout row,View v) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,-2,1);
        p.topMargin=dp(row.getContext(),8);
        if(row.getChildCount()>0)p.setMarginStart(dp(row.getContext(),8));
        row.addView(v,p);
    }
}
