package org.folioscan.mobile;

import android.graphics.Bitmap;

/** Two scales of local paper color plus a global reference preserve ink on unevenly lit pages. */
final class PaperTone {
    static final class Field {
        final int w,h,nx,ny,s;
        final int[][] cell;
        final int[] left, mix;
        final int[] global = new int[3];
        int lo,hi,fy;
        Field(Bitmap image,int divisions) {
            w=image.getWidth();h=image.getHeight();
            s=Math.max(5,Math.min(w,h)/divisions);
            nx=(w+s-1)/s;ny=(h+s-1)/s;
            cell=new int[ny][nx*3];left=new int[w];mix=new int[w];
            int[] row=new int[w];int hop=Math.max(1,s/14);
            int[][] overall=new int[3][64];
            for(int cy=0;cy<ny;cy++){
                int[][] counts=new int[nx*3][64];
                for(int y=cy*s;y<Math.min(h,(cy+1)*s);y+=hop){
                    image.getPixels(row,0,w,0,y,w,1);
                    for(int x=0;x<w;x+=hop){
                        int pos=(x/s)*3,v=row[x];
                        for(int c=0;c<3;c++){int bin=(v>>>(16-8*c+2))&63;counts[pos+c][bin]++;overall[c][bin]++;}
                    }
                }
                for(int i=0;i<nx*3;i++)cell[cy][i]=percentile(counts[i],87);
            }
            for(int c=0;c<3;c++)global[c]=percentile(overall[c],90);
            for(int x=0;x<w;x++){double p=Math.max(0,Math.min(nx-1,(x+.5)/s-.5));left[x]=(int)p;mix[x]=(int)((p-left[x])*256);}
        }
        private static int percentile(int[] counts,int percent){
            int count=0;for(int a:counts)count+=a;
            int run=0;for(int i=0;i<counts.length;i++){run+=counts[i];if(run*100>=percent*count)return i*4+2;}
            return 254;
        }
        void row(int y){double p=Math.max(0,Math.min(ny-1,(y+.5)/s-.5));lo=(int)p;hi=Math.min(ny-1,lo+1);fy=(int)((p-lo)*256);}
        int white(int x,int channel){
            int a=left[x],b=Math.min(nx-1,a+1),f=mix[x];a=a*3+channel;b=b*3+channel;
            int t=cell[lo][a]*(256-f)+cell[lo][b]*f;
            int u=cell[hi][a]*(256-f)+cell[hi][b]*f;
            return (t*(256-fy)+u*fy+32768)>>16;
        }
    }
    // Parameters fitted on development reference scans. Four other pairs were withheld.
    private static final int[] CURVE = {
        253, 253, 253, 252, 252, 251, 251, 251, 251, 251, 251, 251, 251, 251, 251, 251, 251,
        251, 251, 251, 251, 250, 248, 245, 243, 241, 239, 236, 231, 223, 217, 213, 209, 206,
        204, 201, 197, 194, 190, 189, 188, 185, 181, 178, 176, 173, 171, 169, 167, 165, 164,
        163, 160, 158, 156, 155, 155, 155, 155, 154, 150, 147, 144, 142, 137, 134, 131, 129,
        128, 126, 124, 124, 124, 124, 119, 116, 114, 113, 110, 107, 103, 99, 95, 94, 93,
        93, 93, 91, 87, 84, 83, 82, 82, 82, 80, 78, 74, 71, 71, 71, 71, 71,
        71, 71, 65, 65, 65, 65, 65, 65, 65, 65, 65, 65, 59, 59, 59, 56, 22,
        14, 11, 8, 7, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
    };
    private static final float[][] RESIDUAL = {
        {18.512f, 0.0f, -12.604f, 0.0f, 8.598f, 0.345f, -1.36f, -0.853f},
        {17.572f, 2.486f, -12.582f, 3.081f, 2.634f, 0.149f, -3.558f, 0.137f},
        {17.835f, -2.567f, -6.319f, -14.568f, 0.124f, 1.384f, -0.001f, -1.724f},
        {13.103f, 0.0f, -6.064f, 0.0f, 6.444f, 0.104f, -0.403f, -0.44f},
    };

    private static int map(int raw, int lum, int near, int wide, int global, int chroma, int channel) {
        float paper = near * 0.4419f + wide * 0.4856f + global * 0.0725f;
        float deficit = (paper - raw + (lum - raw) * -0.1215f) * 255 / (Math.max(45, paper) * 0.2485f + 144.28800f);
        int bin = Math.min(150, Math.max(0, Math.round((deficit + 20f) * .70f)));
        float value = CURVE[bin];
        value += RESIDUAL[0][((near - wide >= -52) ? 4 : 0) | ((chroma >= 7) ? 2 : 0) | ((near - wide >= -21) ? 1 : 0)];
        value += RESIDUAL[1][((near - wide >= -52) ? 4 : 0) | ((chroma >= 7) ? 2 : 0) | ((lum >= 82) ? 1 : 0)];
        value += RESIDUAL[2][((near - wide >= -52) ? 4 : 0) | ((chroma >= 7) ? 2 : 0) | ((global - wide >= 21) ? 1 : 0)];
        value += RESIDUAL[3][((near - wide >= -52) ? 4 : 0) | ((chroma >= 6) ? 2 : 0) | ((near - wide >= -21) ? 1 : 0)];
        return value >= 249 ? 255 : Math.max(0, Math.min(255, Math.round(value)));
    }

    static void apply(Bitmap image) {
        Field fine = new Field(image, 50);
        Field broad = new Field(image, 9);
        int w=image.getWidth(), h=image.getHeight();
        int[] row=new int[w];
        for(int y=0;y<h;y++){
            fine.row(y); broad.row(y); image.getPixels(row,0,w,0,y,w,1);
            for(int x=0;x<w;x++){
                int c=row[x],r=(c>>>16)&255,g=(c>>>8)&255,b=c&255;
                int lum=(77*r+150*g+29*b+128)>>8;
                int chroma=Math.max(r,Math.max(g,b))-Math.min(r,Math.min(g,b));
                r=map(r,lum,fine.white(x,0),broad.white(x,0),broad.global[0],chroma,0);
                g=map(g,lum,fine.white(x,1),broad.white(x,1),broad.global[1],chroma,1);
                b=map(b,lum,fine.white(x,2),broad.white(x,2),broad.global[2],chroma,2);
                row[x]=0xff000000|(r<<16)|(g<<8)|b;
            }
            image.setPixels(row,0,w,0,y,w,1);
        }
    }
    private PaperTone() {}
}
