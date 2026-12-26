ivec3 world;

int packedWord(sampler2D image,int at) {
    uvec4 v=uvec4(texelFetch(image,ivec2(at&255,at>>8),0)*255.0+0.5);
    return int(v.r|(v.g<<8u)|(v.b<<16u)|(v.a<<24u));
}
int word(int at) { return packedWord(BIOME_NOISE,at); }
float number(int at) { uint hi=uint(word(at+1)),lo=uint(word(at));
    int exponent=int((hi>>20u)&2047u);
    if(exponent==0)return 0.0;
    float fraction=1.0+float(hi&1048575u)/1048576.0+float(lo)/4503599627370496.0;
    return ((hi>>31u)==0u?1.0:-1.0)*fraction*exp2(float(exponent-1023)); }
int perm(int at,int x) { return word(at+(x&255)); }
float lerpd(float t,float a,float b) { return a+t*(b-a); }
float lerpf(float t,float a,float b) { return a+t*(b-a); }
float fade(float t) { return t*t*t*(t*(t*6.0-15.0)+10.0); }
float squeeze(float v) { float x=clamp(v,-1.0,1.0); return x/2.0-x*x*x/24.0; }

struct Fixed3 { uvec2 x;uvec2 y;uvec2 z; };
#define NoisePosition Fixed3
uvec2 negate64(uvec2 a) {return add64(~a,uvec2(1,0));}
bool negative64(uvec2 a) {return (a.y&0x80000000u)!=0u;}
uvec2 fixedMul(uvec2 a,uvec2 b,uint bits) {
    bool negative=negative64(a)!=negative64(b);
    if(negative64(a))a=negate64(a);
    if(negative64(b))b=negate64(b);
    uvec2 p0=mul32(a.x,b.x),p1=mul32(a.x,b.y),p2=mul32(a.y,b.x),p3=mul32(a.y,b.y);
    uvec2 mid=add64(uvec2(p0.y,0),p1);
    uint carry=uint(less64(mid,p1));
    uvec2 next=add64(mid,p2);carry+=uint(less64(next,mid));
    uint w1=next.x,w2=next.y+p3.x,w3=p3.y+carry+uint(w2<next.y);
    uint shift=bits-32u;
    uvec2 result=uvec2((w1>>shift)|(w2<<(32u-shift)),(w2>>shift)|(w3<<(32u-shift)));
    return negative?negate64(result):result;
}
uvec2 fixedFloat(float v) {
    float magnitude=abs(v),whole=floor(magnitude),fraction=(magnitude-whole)*32.0;
    uint hi=(uint(whole)<<5u)|uint(floor(fraction));
    uint lo=uint(fract(fraction)*4294967296.0);
    uvec2 result=uvec2(lo,hi);return v<0.0?negate64(result):result;
}
uvec2 fixedNumber(int at) {
    uint hi=uint(word(at+1)),lo=uint(word(at));
    int exponent=int((hi>>20u)&2047u)-1023;
    if(exponent==-1023)return uvec2(0);
    uvec2 mantissa=uvec2(lo,(hi&1048575u)|1048576u);
    int shift=exponent-15;uvec2 result;
    if(shift<=-64)return uvec2(0);
    if(shift<=-32)result=uvec2(mantissa.y>>uint(-shift-32),0);
    else if(shift<0)result=uvec2((mantissa.x>>uint(-shift))|(mantissa.y<<uint(32+shift)),mantissa.y>>uint(-shift));
    else if(shift==0)result=mantissa;
    else if(shift<32)result=uvec2(mantissa.x<<uint(shift),(mantissa.y<<uint(shift))|(mantissa.x>>uint(32-shift)));
    else if(shift<64)result=uvec2(0,mantissa.x<<uint(shift-32));
    else result=uvec2(0);
    return (hi>>31u)!=0u?negate64(result):result;
}
Fixed3 fromFloat(vec3 v) {return Fixed3(fixedFloat(v.x),fixedFloat(v.y),fixedFloat(v.z));}
Fixed3 addPosition(Fixed3 a,Fixed3 b) {return Fixed3(add64(a.x,b.x),add64(a.y,b.y),add64(a.z,b.z));}
Fixed3 mulPosition(Fixed3 a,Fixed3 b,uint bits) {return Fixed3(fixedMul(a.x,b.x,bits),fixedMul(a.y,b.y,bits),fixedMul(a.z,b.z,bits));}
NoisePosition position(ivec3 p,Fixed3 scale,vec3 shift) {
    Fixed3 exact=Fixed3(uvec2(0,uint(p.x)<<5u),uvec2(0,uint(p.y)<<5u),uvec2(0,uint(p.z)<<5u));
    return addPosition(mulPosition(exact,scale,61u),fromFloat(shift));
}
NoisePosition secondPosition(NoisePosition p) {
    uvec2 f=uvec2(38927360u,546602711u);
    return mulPosition(p,Fixed3(f,f,f),61u);
}
const vec3 gradients[16]=vec3[16](
    vec3(1,1,0),vec3(-1,1,0),vec3(1,-1,0),vec3(-1,-1,0),
    vec3(1,0,1),vec3(-1,0,1),vec3(1,0,-1),vec3(-1,0,-1),
    vec3(0,1,1),vec3(0,-1,1),vec3(0,1,-1),vec3(0,-1,-1),
    vec3(1,1,0),vec3(0,-1,1),vec3(-1,1,0),vec3(0,-1,-1));
float grad(int hash,vec3 p) { vec3 g=gradients[hash&15]; return g.x*p.x+g.y*p.y+g.z*p.z; }
void splitNoisePosition(int offset,NoisePosition p,out ivec3 cell,out vec3 q) {
    p=addPosition(p,Fixed3(fixedNumber(offset),fixedNumber(offset+2),fixedNumber(offset+4)));
    cell=ivec3(int(p.x.y)>>5,int(p.y.y)>>5,int(p.z.y)>>5);
    q=vec3(p.x.y&31u,p.y.y&31u,p.z.y&31u)/32.0+vec3(p.x.x,p.y.x,p.z.x)/137438953472.0;
}
uvec2 wrapFixed(uvec2 p) {p.y=((p.y&0x3fffffffu)^0x20000000u)-0x20000000u;return p;}
NoisePosition octavePosition(NoisePosition p,int at) {
    uvec2 f=fixedNumber(at+6);
    p=mulPosition(p,Fixed3(f,f,f),37u);
    return Fixed3(wrapFixed(p.x),wrapFixed(p.y),wrapFixed(p.z));
}

float improved(int offset,NoisePosition p) {
    ivec3 cell;vec3 q;splitNoisePosition(offset,p,cell,q);
    int at=offset+12;
    int a=perm(at,cell.x), b=perm(at,cell.x+1);
    int c=perm(at,a+cell.y), d=perm(at,a+cell.y+1),e=perm(at,b+cell.y),f=perm(at,b+cell.y+1);
    float u=fade(q.x),v=fade(q.y),w=fade(q.z);
    float z0=lerpd(v,lerpd(u,grad(perm(at,c+cell.z),q),grad(perm(at,e+cell.z),q-vec3(1,0,0))),
        lerpd(u,grad(perm(at,d+cell.z),q-vec3(0,1,0)),grad(perm(at,f+cell.z),q-vec3(1,1,0))));
    float z1=lerpd(v,lerpd(u,grad(perm(at,c+cell.z+1),q-vec3(0,0,1)),grad(perm(at,e+cell.z+1),q-vec3(1,0,1))),
        lerpd(u,grad(perm(at,d+cell.z+1),q-vec3(0,1,1)),grad(perm(at,f+cell.z+1),q-vec3(1,1,1))));
    return lerpd(w,z0,z1);
}
float octaves(int base,int count,NoisePosition p) {
    float result=0.0;
    for(int i=0;i<count;i++) {
        int at=base+i*268;
        result+=number(at+8)*improved(at,octavePosition(p,at))*number(at+10);
    }
    return result;
}
float extendSpline(float x,float knot,float value,float slope) { return slope==0.0?value:value+slope*(x-knot); }
float cubicSpline(float x,float a,float b,float av,float bv,float ad,float bd) {
    float t=(x-a)/(b-a),p=ad*(b-a)-(bv-av),q=-bd*(b-a)+(bv-av);
    return lerpf(t,av,bv)+t*(1.0-t)*lerpf(t,p,q);
}
