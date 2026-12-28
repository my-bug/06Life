/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Stable preference IDs. Keep old installations on their existing theme. */
public enum ClusterTheme {
    SHANHAI(0,"山海之间"), PRAIRIE(1,"噜途日记 · 草原兜风"), LAKESIDE(2,"湖畔晚风");

    public final int id;
    public final String label;

    ClusterTheme(int id,String label){this.id=id;this.label=label;}

    public static ClusterTheme from(int id){
        for(ClusterTheme theme:values())if(theme.id==id)return theme;
        return SHANHAI;
    }
}
