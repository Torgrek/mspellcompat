/*
 * MSpellCompat Biolith 3.0.14 full replacement/sub-biome selection kernel.
 * Implements Biolith's built-in OpenSimplex2 replacement noise and built-in criterion types.
 * Custom/unknown criteria and near-threshold values return -1 so the original Java path handles
 * that query. Float contraction is disabled to stay aligned with Java's strict float operations.
 */
#pragma OPENCL EXTENSION cl_khr_fp64 : enable
#pragma OPENCL FP_CONTRACT OFF

#define PRIME_X ((ulong)0x5205402B9270C86FUL)
#define PRIME_Y ((ulong)0x598CD327003817B5UL)
#define PRIME_Z ((ulong)0x5BCC226E9FA0BACBUL)
#define HASH_MULTIPLIER ((ulong)0x53A3F72DEEC546F5UL)
#define SEED_FLIP_3D ((ulong)0xAD2AB84D169129D7UL)
#define SKEW_2D 0.366025403784439
#define UNSKEW_2D (-0.21132486540518713)
#define ROOT3OVER3 0.577350269189626
#define ROTATE_3D_ORTHOGONALIZER (-0.21132486540518713)
#define NORMALIZER_2D 0.01001634121365712
#define NORMALIZER_3D 0.07969837668935331
#define RSQUARED_2D 0.5f
#define RSQUARED_3D 0.6f
#define EPSILON_BOUNDARY 0.000001f

#define OP_TRUE 0
#define OP_FALSE 1
#define OP_VALUE 2
#define OP_DEVIATION 3
#define OP_RATIO 4
#define OP_ORIGINAL 5
#define OP_NEIGHBOR 6
#define OP_ALTERNATE 7
#define OP_ALL 8
#define OP_ANY 9
#define OP_NOT 10

__constant float GRAD2_RAW[48] = {
    0.38268343236509f, 0.923879532511287f,
    0.923879532511287f, 0.38268343236509f,
    0.923879532511287f, -0.38268343236509f,
    0.38268343236509f, -0.923879532511287f,
    -0.38268343236509f, -0.923879532511287f,
    -0.923879532511287f, -0.38268343236509f,
    -0.923879532511287f, 0.38268343236509f,
    -0.38268343236509f, 0.923879532511287f,
    0.130526192220052f, 0.99144486137381f,
    0.608761429008721f, 0.793353340291235f,
    0.793353340291235f, 0.608761429008721f,
    0.99144486137381f, 0.130526192220051f,
    0.99144486137381f, -0.130526192220051f,
    0.793353340291235f, -0.60876142900872f,
    0.608761429008721f, -0.793353340291235f,
    0.130526192220052f, -0.99144486137381f,
    -0.130526192220052f, -0.99144486137381f,
    -0.608761429008721f, -0.793353340291235f,
    -0.793353340291235f, -0.608761429008721f,
    -0.99144486137381f, -0.130526192220052f,
    -0.99144486137381f, 0.130526192220051f,
    -0.793353340291235f, 0.608761429008721f,
    -0.608761429008721f, 0.793353340291235f,
    -0.130526192220052f, 0.99144486137381f
};

/* The fourth component is zero in Biolith's 3D gradient table. */
__constant float GRAD3_RAW[192] = {
    2.22474487139f, 2.22474487139f, -1.0f, 0.0f,
    2.22474487139f, 2.22474487139f, 1.0f, 0.0f,
    3.0862664687972017f, 1.1721513422464978f, 0.0f, 0.0f,
    1.1721513422464978f, 3.0862664687972017f, 0.0f, 0.0f,
    -2.22474487139f, 2.22474487139f, -1.0f, 0.0f,
    -2.22474487139f, 2.22474487139f, 1.0f, 0.0f,
    -1.1721513422464978f, 3.0862664687972017f, 0.0f, 0.0f,
    -3.0862664687972017f, 1.1721513422464978f, 0.0f, 0.0f,
    -1.0f, -2.22474487139f, -2.22474487139f, 0.0f,
    1.0f, -2.22474487139f, -2.22474487139f, 0.0f,
    0.0f, -3.0862664687972017f, -1.1721513422464978f, 0.0f,
    0.0f, -1.1721513422464978f, -3.0862664687972017f, 0.0f,
    -1.0f, -2.22474487139f, 2.22474487139f, 0.0f,
    1.0f, -2.22474487139f, 2.22474487139f, 0.0f,
    0.0f, -1.1721513422464978f, 3.0862664687972017f, 0.0f,
    0.0f, -3.0862664687972017f, 1.1721513422464978f, 0.0f,
    -2.22474487139f, -2.22474487139f, -1.0f, 0.0f,
    -2.22474487139f, -2.22474487139f, 1.0f, 0.0f,
    -3.0862664687972017f, -1.1721513422464978f, 0.0f, 0.0f,
    -1.1721513422464978f, -3.0862664687972017f, 0.0f, 0.0f,
    -2.22474487139f, -1.0f, -2.22474487139f, 0.0f,
    -2.22474487139f, 1.0f, -2.22474487139f, 0.0f,
    -1.1721513422464978f, 0.0f, -3.0862664687972017f, 0.0f,
    -3.0862664687972017f, 0.0f, -1.1721513422464978f, 0.0f,
    -2.22474487139f, -1.0f, 2.22474487139f, 0.0f,
    -2.22474487139f, 1.0f, 2.22474487139f, 0.0f,
    -3.0862664687972017f, 0.0f, 1.1721513422464978f, 0.0f,
    -1.1721513422464978f, 0.0f, 3.0862664687972017f, 0.0f,
    -1.0f, 2.22474487139f, -2.22474487139f, 0.0f,
    1.0f, 2.22474487139f, -2.22474487139f, 0.0f,
    0.0f, 1.1721513422464978f, -3.0862664687972017f, 0.0f,
    0.0f, 3.0862664687972017f, -1.1721513422464978f, 0.0f,
    -1.0f, 2.22474487139f, 2.22474487139f, 0.0f,
    1.0f, 2.22474487139f, 2.22474487139f, 0.0f,
    0.0f, 3.0862664687972017f, 1.1721513422464978f, 0.0f,
    0.0f, 1.1721513422464978f, 3.0862664687972017f, 0.0f,
    2.22474487139f, -2.22474487139f, -1.0f, 0.0f,
    2.22474487139f, -2.22474487139f, 1.0f, 0.0f,
    1.1721513422464978f, -3.0862664687972017f, 0.0f, 0.0f,
    3.0862664687972017f, -1.1721513422464978f, 0.0f, 0.0f,
    2.22474487139f, -1.0f, -2.22474487139f, 0.0f,
    2.22474487139f, 1.0f, -2.22474487139f, 0.0f,
    3.0862664687972017f, 0.0f, -1.1721513422464978f, 0.0f,
    1.1721513422464978f, 0.0f, -3.0862664687972017f, 0.0f,
    2.22474487139f, -1.0f, 2.22474487139f, 0.0f,
    2.22474487139f, 1.0f, 2.22474487139f, 0.0f,
    1.1721513422464978f, 0.0f, 3.0862664687972017f, 0.0f,
    3.0862664687972017f, 0.0f, 1.1721513422464978f, 0.0f
};

inline long abs_long(long x) { return x < 0L ? -x : x; }
inline int fast_floor_d(double x) { int i=(int)x; return x < (double)i ? i-1 : i; }
inline int fast_round_d(double x) { return x < 0.0 ? (int)(x-0.5) : (int)(x+0.5); }
inline ulong java_hash_shift(ulong hash) { return (ulong)(as_long(hash) >> 58); }

inline float grad2(long seed, ulong xsvp, ulong ysvp, float dx, float dy) {
    ulong hash = ((ulong)seed) ^ xsvp ^ ysvp;
    hash *= HASH_MULTIPLIER;
    hash ^= java_hash_shift(hash);
    int gi = ((int)hash) & 254;
    int idx = gi % 48;
    float gx = (float)((double)GRAD2_RAW[idx] / NORMALIZER_2D);
    float gy = (float)((double)GRAD2_RAW[idx+1] / NORMALIZER_2D);
    return gx * dx + gy * dy;
}

inline float grad3(long seed, ulong xrvp, ulong yrvp, ulong zrvp, float dx, float dy, float dz) {
    ulong hash = (((ulong)seed) ^ xrvp) ^ (yrvp ^ zrvp);
    hash *= HASH_MULTIPLIER;
    hash ^= java_hash_shift(hash);
    int gi = ((int)hash) & 1020;
    int idx = gi % 192;
    float gx = (float)((double)GRAD3_RAW[idx] / NORMALIZER_3D);
    float gy = (float)((double)GRAD3_RAW[idx+1] / NORMALIZER_3D);
    float gz = (float)((double)GRAD3_RAW[idx+2] / NORMALIZER_3D);
    return (gx * dx + gy * dy) + gz * dz;
}

inline float noise2_biolith(long seed, double x, double y) {
    double s = SKEW_2D * (x + y);
    double xs = x + s, ys = y + s;
    int xsb = fast_floor_d(xs), ysb = fast_floor_d(ys);
    float xi = (float)(xs - (double)xsb), yi = (float)(ys - (double)ysb);
    ulong xsbp = ((ulong)((long)xsb)) * PRIME_X;
    ulong ysbp = ((ulong)((long)ysb)) * PRIME_Y;
    float t = (xi + yi) * (float)UNSKEW_2D;
    float dx0 = xi + t, dy0 = yi + t;
    float value = 0.0f;
    float a0 = RSQUARED_2D - dx0*dx0 - dy0*dy0;
    if (a0 > 0.0f) value = (a0*a0)*(a0*a0)*grad2(seed,xsbp,ysbp,dx0,dy0);
    float a1 = (float)(2.0 * (1.0 + 2.0*UNSKEW_2D) * (1.0/UNSKEW_2D + 2.0)) * t
             + ((float)(-2.0 * (1.0 + 2.0*UNSKEW_2D) * (1.0 + 2.0*UNSKEW_2D)) + a0);
    if (a1 > 0.0f) {
        float dx1 = dx0 - (float)(1.0 + 2.0*UNSKEW_2D);
        float dy1 = dy0 - (float)(1.0 + 2.0*UNSKEW_2D);
        value += (a1*a1)*(a1*a1)*grad2(seed,xsbp+PRIME_X,ysbp+PRIME_Y,dx1,dy1);
    }
    if (dy0 > dx0) {
        float dx2 = dx0 - (float)UNSKEW_2D;
        float dy2 = dy0 - (float)(UNSKEW_2D + 1.0);
        float a2 = RSQUARED_2D - dx2*dx2 - dy2*dy2;
        if (a2 > 0.0f) value += (a2*a2)*(a2*a2)*grad2(seed,xsbp,ysbp+PRIME_Y,dx2,dy2);
    } else {
        float dx2 = dx0 - (float)(UNSKEW_2D + 1.0);
        float dy2 = dy0 - (float)UNSKEW_2D;
        float a2 = RSQUARED_2D - dx2*dx2 - dy2*dy2;
        if (a2 > 0.0f) value += (a2*a2)*(a2*a2)*grad2(seed,xsbp+PRIME_X,ysbp,dx2,dy2);
    }
    return value;
}

inline float noise3_unrotated_biolith(long seed, double xr, double yr, double zr) {
    int xrb=fast_round_d(xr), yrb=fast_round_d(yr), zrb=fast_round_d(zr);
    float xri=(float)(xr-(double)xrb), yri=(float)(yr-(double)yrb), zri=(float)(zr-(double)zrb);
    int xNSign=((int)(-1.0f-xri))|1;
    int yNSign=((int)(-1.0f-yri))|1;
    int zNSign=((int)(-1.0f-zri))|1;
    float ax0=xNSign * -xri, ay0=yNSign * -yri, az0=zNSign * -zri;
    ulong xrbp=((ulong)((long)xrb))*PRIME_X;
    ulong yrbp=((ulong)((long)yrb))*PRIME_Y;
    ulong zrbp=((ulong)((long)zrb))*PRIME_Z;
    float value=0.0f;
    float a=(RSQUARED_3D-xri*xri)-(yri*yri+zri*zri);
    for (int l=0;;l++) {
        if (a>0.0f) value += (a*a)*(a*a)*grad3(seed,xrbp,yrbp,zrbp,xri,yri,zri);
        if (ax0>=ay0 && ax0>=az0) {
            float b=a+ax0+ax0;
            if (b>1.0f) {
                b-=1.0f;
                ulong xp = xNSign > 0 ? xrbp-PRIME_X : xrbp+PRIME_X;
                value += (b*b)*(b*b)*grad3(seed,xp,yrbp,zrbp,xri+(float)xNSign,yri,zri);
            }
        } else if (ay0>ax0 && ay0>=az0) {
            float b=a+ay0+ay0;
            if (b>1.0f) {
                b-=1.0f;
                ulong yp = yNSign > 0 ? yrbp-PRIME_Y : yrbp+PRIME_Y;
                value += (b*b)*(b*b)*grad3(seed,xrbp,yp,zrbp,xri,yri+(float)yNSign,zri);
            }
        } else {
            float b=a+az0+az0;
            if (b>1.0f) {
                b-=1.0f;
                ulong zp = zNSign > 0 ? zrbp-PRIME_Z : zrbp+PRIME_Z;
                value += (b*b)*(b*b)*grad3(seed,xrbp,yrbp,zp,xri,yri,zri+(float)zNSign);
            }
        }
        if (l==1) break;
        ax0=0.5f-ax0; ay0=0.5f-ay0; az0=0.5f-az0;
        xri=(float)xNSign*ax0; yri=(float)yNSign*ay0; zri=(float)zNSign*az0;
        a+=(0.75f-ax0)-(ay0+az0);
        if (xNSign<0) xrbp+=PRIME_X;
        if (yNSign<0) yrbp+=PRIME_Y;
        if (zNSign<0) zrbp+=PRIME_Z;
        xNSign=-xNSign; yNSign=-yNSign; zNSign=-zNSign;
        seed = as_long(((ulong)seed) ^ SEED_FLIP_3D);
    }
    return value;
}

inline float noise3_improve_xz_biolith(long seed, double x, double y, double z) {
    double xz=x+z;
    double s2=xz*ROTATE_3D_ORTHOGONALIZER;
    double yy=y*ROOT3OVER3;
    double xr=x+s2+yy;
    double zr=z+s2+yy;
    double yr=xz*(-ROOT3OVER3)+yy;
    return noise3_unrotated_biolith(seed,xr,yr,zr);
}

inline double biolith_local_noise(
    int x, int y, int z,
    __global const long *noiseLongs,
    __global const double *scales,
    int mode)
{
    long seed=noiseLongs[0];
    int s0=(int)noiseLongs[1], s1=(int)noiseLongs[2], s2=(int)noiseLongs[3], s3=(int)noiseLongs[4];
    int s4=(int)noiseLongs[5], s5=(int)noiseLongs[6], s6=(int)noiseLongs[7], s7=(int)noiseLongs[8];
    double n;
    if (mode==0) {
        n=(double)noise2_biolith(seed, ((double)x+s0)/scales[0], ((double)z+s1)/scales[0]);
        n+=(double)(noise2_biolith(seed, ((double)x+s2)/scales[1], ((double)z+s3)/scales[1])/8.0f);
        n+=(double)(noise2_biolith(seed, ((double)x+s4)/scales[2], ((double)z+s5)/scales[2])/16.0f);
        n+=(double)(noise2_biolith(seed, ((double)x+s6)/scales[3], ((double)z+s7)/scales[3])/32.0f);
        n/=1.21875;
        n=n*0.5375+0.5;
    } else if (mode==2) {
        n=(double)noise2_biolith(seed, ((double)x+s0)/scales[0], ((double)z+s1)/scales[0]);
        n+=(double)(noise2_biolith(seed, ((double)x+s2)/scales[1], ((double)z+s3)/scales[1])/4.0f);
        n+=(double)(noise2_biolith(seed, ((double)x+s4)/scales[2], ((double)z+s5)/scales[2])/16.0f);
        n+=(double)(noise2_biolith(seed, ((double)x+s6)/scales[3], ((double)z+s7)/scales[3])/32.0f);
        n/=1.3125;
        n=n*0.5375+0.5;
    } else {
        n=(double)noise3_improve_xz_biolith(seed, ((double)x+s0)/scales[0], ((double)y+s0)/scales[1], ((double)z+s1)/scales[0]);
        n+=(double)(noise3_improve_xz_biolith(seed, ((double)x+s4)/scales[2], ((double)y+s0)/scales[3], ((double)z+s5)/scales[2])/16.0f);
        n+=(double)(noise3_improve_xz_biolith(seed, ((double)x+s6)/scales[3], ((double)y+s0)/scales[4], ((double)z+s7)/scales[3])/32.0f);
        n/=1.09375;
        n=n*0.5375+0.5;
    }
    if (n<0.0) return 0.0;
    if (n>1.0) return 1.0;
    return n;
}

inline long parameter_value(int ordinal, __global const long *query, int y,
                            __global const long *noiseLongs) {
    __global const long *target = query + 3;
    if (ordinal>=0 && ordinal<=5) return target[ordinal];
    if (ordinal==6) {
        long w=target[5];
        long inner=abs_long(w*3L);
        return 10000L-abs_long(inner-20000L);
    }
    if (ordinal==7) {
        // Match Biolith's clampedMap -> long conversion without narrowing world-height values to float.
        double bottom=(double)noiseLongs[10], top=(double)noiseLongs[11];
        double yBlock=(double)(((long)y)*4L);
        double sea=(double)noiseLongs[12];
        double a=(top==bottom) ? 15000.0 : clamp((yBlock-bottom)/(top-bottom),0.0,1.0)*(-30000.0)+15000.0;
        double b=(top==bottom) ? 15000.0 : clamp((sea-bottom)/(top-bottom),0.0,1.0)*(-30000.0)+15000.0;
        long value=(long)a-(long)b;
        return max(target[4],value);
    }
    return 0L;
}

inline long pv_bound(long weird) { return 10000L-abs_long(abs_long(weird*3L)-20000L); }

inline long criterion_center(int ordinal, int leaf, __global const long *bounds) {
    int base=leaf*14;
    if (ordinal>=0 && ordinal<=5) {
        long lo=bounds[base+ordinal*2], hi=bounds[base+ordinal*2+1];
        return (lo+hi)/2L;
    }
    if (ordinal==6) {
        long wmin=bounds[base+5*2], wmax=bounds[base+5*2+1];
        long p1=pv_bound(wmin), p2=pv_bound(wmax);
        long pvMin=(wmin<0L && wmax>0L) ? -10000L : min(p1,p2);
        long pvMax=((wmin < -6666L && wmax > -6666L) || (wmin < 6666L && wmax > 6666L)) ? 10000L : max(p1,p2);
        return (pvMin+pvMax)/2L;
    }
    return 0L;
}

inline int direct_result(int source, double localNoise, __global const int *directOffsets,
                         __global const int *directDestinations, __global const double *directEnds,
                         __global const float *directStarts, __global const float *directRangeEnds,
                         int biomeCount, int *hasRange, float *rangeMin, float *rangeMax,
                         int *ambiguous) {
    if (source<0 || source>=biomeCount) return source;
    for (int i=directOffsets[source];i<directOffsets[source+1];i++) {
        if (fabs(localNoise-directEnds[i]) < (double)EPSILON_BOUNDARY) *ambiguous=1;
        if (directEnds[i] >= localNoise) {
            *hasRange=1;
            *rangeMin=directStarts[i];
            *rangeMax=directRangeEnds[i];
            int dest=directDestinations[i];
            return dest>=0 ? dest : source;
        }
    }
    return source;
}

inline int evaluate_program(int start, int length, __global const int *opcodes,
                            __global const int *opArgs, __global const int *opAux,
                            __global const float *opMins, __global const float *opMaxes,
                            __global const int *targetMatches, __global const int *directOffsets,
                            __global const int *directDestinations, __global const double *directEnds,
                            __global const float *directStarts, __global const float *directRangeEnds,
                            __global const long *treeBounds, __global const long *query,
                            __global const long *noiseLongs, __global const double *noiseScales,
                            int biomeCount, int targetCount, int dimensionMode,
                            double localNoise, int hasRange, float rangeMin, float rangeMax,
                            int *ambiguous) {
    float stack[128]; int top=0;
    int baseId=(int)query[10], secondId=(int)query[11];
    for (int j=0;j<length;j++) {
        int at=start+j, op=opcodes[at], arg=opArgs[at], aux=opAux[at];
        float value=0.0f;
        if (op==OP_TRUE) { stack[top++]=1.0f; continue; }
        if (op==OP_FALSE) { stack[top++]=0.0f; continue; }
        if (op==OP_VALUE || op==OP_DEVIATION) {
            long p=parameter_value(arg,query,(int)query[1],noiseLongs);
            if (op==OP_VALUE) value=(float)p/10000.0f;
            else {
                int leaf=(int)query[12];
                long center=criterion_center(arg,leaf,treeBounds);
                value=(float)(p-center)/10000.0f;
            }
            if (fabs(value-opMins[at])<EPSILON_BOUNDARY || fabs(value-opMaxes[at])<EPSILON_BOUNDARY) *ambiguous=1;
            stack[top++]=(value>=opMins[at] && value<=opMaxes[at]) ? 1.0f : 0.0f;
            continue;
        }
        if (op==OP_RATIO) {
            int leaf=(int)query[12], base=leaf*14;
            float ratio;
            if (arg==0) {
                long total=0L;
                for (int axis=0;axis<6;axis++) {
                    long lo=treeBounds[base+axis*2], hi=treeBounds[base+axis*2+1];
                    long center=(lo+hi)/2L, delta=center-query[3+axis];
                    total+=delta*delta;
                }
                long delta=treeBounds[base+12]-query[9]; total+=delta*delta;
                ratio=sqrt((float)total)/10000.0f;
                if (hasRange) {
                    if (rangeMin<=0.0f && rangeMax<1.0f) ratio=fmax((float)localNoise,ratio);
                    else if (rangeMax>=1.0f) ratio=fmax(1.0f-(float)localNoise,ratio);
                    else ratio=fmax(fabs((float)localNoise-(rangeMin+rangeMax)/2.0f),ratio);
                }
            } else {
                long best=query[14], second=query[15];
                if ((int)query[16]==0) ratio=1.0f;
                else if (second==0L) ratio=0.0f;
                else ratio=(float)(second-best)/(float)second;
                if (hasRange) {
                    if (rangeMin<=0.0f && rangeMax<1.0f) ratio=fmin(rangeMax-(float)localNoise,ratio);
                    else if (rangeMax>=1.0f) ratio=fmin((float)localNoise-rangeMin,ratio);
                    else ratio=fmin(fmin((float)localNoise-rangeMin,rangeMax-(float)localNoise),ratio);
                }
            }
            if (fabs(ratio-opMins[at])<EPSILON_BOUNDARY || fabs(ratio-opMaxes[at])<EPSILON_BOUNDARY) *ambiguous=1;
            stack[top++]=(ratio>=opMins[at] && ratio<=opMaxes[at]) ? 1.0f : 0.0f;
            continue;
        }
        if (op==OP_ORIGINAL || op==OP_NEIGHBOR) {
            int biome=(op==OP_ORIGINAL) ? baseId : secondId;
            int matches=0;
            if (biome>=0 && biome<biomeCount && arg>=0 && arg<targetCount)
                matches=targetMatches[arg*biomeCount+biome];
            stack[top++]=matches ? 1.0f : 0.0f;
            continue;
        }
        if (op==OP_ALTERNATE) {
            int alt=aux, hr=0, altId=alt; float rmin=0.0f,rmax=1.0f;
            altId=direct_result(alt,localNoise,directOffsets,directDestinations,directEnds,
                                directStarts,directRangeEnds,biomeCount,&hr,&rmin,&rmax,ambiguous);
            int matches=0;
            if (altId>=0 && altId<biomeCount && arg>=0 && arg<targetCount)
                matches=targetMatches[arg*biomeCount+altId];
            stack[top++]=matches ? 1.0f : 0.0f;
            continue;
        }
        if (op==OP_NOT) {
            if (top<1) return -1;
            stack[top-1]=(stack[top-1]==0.0f) ? 1.0f : 0.0f;
            continue;
        }
        if (op==OP_ALL || op==OP_ANY) {
            int count=arg;
            if (count<0 || count>top) return -1;
            int result=(op==OP_ALL) ? 1 : 0;
            for (int i=top-count;i<top;i++) {
                if (op==OP_ALL) result &= (stack[i]!=0.0f);
                else result |= (stack[i]!=0.0f);
            }
            top-=count; stack[top++]=result ? 1.0f : 0.0f;
            continue;
        }
        return -1;
    }
    return top==1 ? (stack[0]!=0.0f ? 1 : 0) : -1;
}

__kernel void mspell_biolith_full_selection(
    __global const long *queries,
    __global const long *treeBounds,
    __global const long *noiseLongs,
    __global const double *noiseScales,
    __global const int *directOffsets,
    __global const int *directDestinations,
    __global const double *directEnds,
    __global const float *directStarts,
    __global const float *directRangeEnds,
    __global const int *subOffsets,
    __global const int *subDestinations,
    __global const int *subProgramStarts,
    __global const int *subProgramLengths,
    __global const int *opcodes,
    __global const int *opArgs,
    __global const int *opAux,
    __global const float *opMins,
    __global const float *opMaxes,
    __global const int *targetMatches,
    const int biomeCount,
    const int targetCount,
    const int treeLeafCount,
    const int directCount,
    const int subRequestCount,
    const int opcodeCount,
    const int dimensionMode,
    const int queryCount,
    __global int *output)
{
    int q=(int)get_global_id(0);
    if (q>=queryCount) return;
    __global const long *query=queries+q*17;
    int baseId=(int)query[10];
    if (baseId<0 || baseId>=biomeCount || (int)query[12]<0 || (int)query[12]>=treeLeafCount
        || targetCount<0 || opcodeCount<0 || directCount<0 || subRequestCount<0) {
        output[q]=-1; return;
    }
    double localNoise=biolith_local_noise((int)query[0],(int)query[1],(int)query[2],noiseLongs,noiseScales,dimensionMode);
    int ambiguous=0;
    int hasRange=0; float rangeMin=0.0f,rangeMax=1.0f;
    int current=direct_result(baseId,localNoise,directOffsets,directDestinations,directEnds,
                              directStarts,directRangeEnds,biomeCount,&hasRange,&rangeMin,&rangeMax,&ambiguous);
    if (current<0 || current>=biomeCount) { output[q]=-1; return; }
    for (int s=subOffsets[current]; s<subOffsets[current+1]; s++) {
        int start=subProgramStarts[s], length=subProgramLengths[s];
        if (start<0 || length<=0 || length>128 || start+length>opcodeCount) { output[q]=-1; return; }
        int matches=evaluate_program(start,length,opcodes,opArgs,opAux,opMins,opMaxes,targetMatches,
            directOffsets,directDestinations,directEnds,directStarts,directRangeEnds,treeBounds,query,
            noiseLongs,noiseScales,biomeCount,targetCount,dimensionMode,localNoise,hasRange,rangeMin,rangeMax,&ambiguous);
        if (matches<0) { output[q]=-1; return; }
        if (matches!=0) { current=subDestinations[s]; break; }
    }
    output[q]=ambiguous ? -1 : current;
}
