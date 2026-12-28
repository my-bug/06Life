/* SPDX-License-Identifier: Apache-2.0 */
package com.sixcast.receiver.core;

/** Fits the decoded image into the entire window without cropping touch targets. */
public final class ProjectionLayout {
    private ProjectionLayout() {}
    public static int[] fit(int availableWidth,int availableHeight,int imageWidth,int imageHeight) {
        if(availableWidth<=0||availableHeight<=0)return new int[]{1,1};
        if(imageWidth<=0||imageHeight<=0)return new int[]{availableWidth,availableHeight};
        double scale=Math.min(availableWidth/(double)imageWidth,availableHeight/(double)imageHeight);
        return new int[]{Math.max(1,Math.min(availableWidth,(int)Math.round(imageWidth*scale))),
            Math.max(1,Math.min(availableHeight,(int)Math.round(imageHeight*scale)))};
    }
}
