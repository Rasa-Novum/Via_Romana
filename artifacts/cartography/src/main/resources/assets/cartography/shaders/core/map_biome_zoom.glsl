uvec2 signed64(int a) { return uvec2(uint(a),a<0?0xffffffffu:0u); }
uvec2 nextSeed(uvec2 a,uvec2 b) {
    return add64(mul64(a,add64(mul64(a,uvec2(0x4c957f2du,0x5851f42du)),uvec2(0xf767814fu,0x14057b7eu))),b);
}
// Fiddle has denominator 10,240: (bits/1024 - 1/2) * 0.9.
// Integer squared distances avoid floating-point order/rounding on the zoom lattice.
int fiddle(uvec2 seed) {return (int(((seed.x>>24u)|(seed.y<<8u))&1023u)-512)*9;}
int fiddledDistance(ivec3 cell,ivec3 relative) {
    uvec2 s=zoomSeed;
    for(int i=0;i<2;i++) {
        s=nextSeed(s,signed64(cell.x));s=nextSeed(s,signed64(cell.y));s=nextSeed(s,signed64(cell.z));
    }
    int dx=fiddle(s);s=nextSeed(s,zoomSeed);
    int dy=fiddle(s);s=nextSeed(s,zoomSeed);
    int dz=fiddle(s);
    ivec3 offset=relative+ivec3(dx,dy,dz);
    return offset.z*offset.z+offset.y*offset.y+offset.x*offset.x;
}
ivec3 selectQuart(ivec3 block) {
    ivec3 shifted=block-ivec3(2),cell=shifted>>2;
    ivec3 local=(shifted&3)*2560;
    int best=2147483647;ivec3 selected=cell;
    for(int i=0;i<8;i++) {
        ivec3 corner=ivec3((i>>2)&1,(i>>1)&1,i&1);
        int distance=fiddledDistance(cell+corner,local-corner*10240);
        if(distance<best) {best=distance;selected=cell+corner;}
    }
    return selected;
}
