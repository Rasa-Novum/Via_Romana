// Java long arithmetic modulo 2^64, using ordinary unsigned 32-bit shader operations.
uvec2 add64(uvec2 a,uvec2 b) { uint low=a.x+b.x; return uvec2(low,a.y+b.y+uint(low<a.x)); }
uvec2 mul32(uint a,uint b) {
    uint a0=a&65535u,a1=a>>16u,b0=b&65535u,b1=b>>16u;
    uint w0=a0*b0,t=a1*b0+(w0>>16u),w1=(t&65535u)+a0*b1;
    uint hi=a1*b1+(t>>16u)+(w1>>16u),lo=(w1<<16u)|(w0&65535u);
    return uvec2(lo,hi);
}
uvec2 mul64(uvec2 a,uvec2 b) {
    uvec2 product=mul32(a.x,b.x);
    return uvec2(product.x,product.y+a.x*b.y+a.y*b.x);
}
bool less64(uvec2 a,uvec2 b) {return a.y<b.y||(a.y==b.y&&a.x<b.x);}
