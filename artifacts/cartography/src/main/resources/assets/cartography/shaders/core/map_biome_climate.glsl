// BIOME_INTEGER
// BIOME_DENSITY

int treeWord(int at) { return packedWord(Sampler1,at); }
int biome(int q[7]) {
    uvec2 best=uvec2(0xffffffffu);
    int id=-1;
    for(int node=0;node<int(DepthParams.z);) {
        int at=node*9;
        uvec2 distance=uvec2(0);
        for(int i=0;i<7;i++) {
            int bounds=treeWord(at+i);
            int minimum=(bounds<<16)>>16,maximum=bounds>>16;
            uint d=uint(max(0,max(minimum-q[i],q[i]-maximum)));
            distance=add64(distance,mul64(uvec2(d,0),uvec2(d,0)));
        }
        int escape=treeWord(at+8);
        if(less64(best,distance)) {node=escape;continue;}
        int value=treeWord(at+7);
        if(value>=0) {
            if(less64(distance,best)) {best=distance;id=value;}
            node=escape;
        } else node++;
    }
    return id;
}

void main() {
    ivec2 pixel=ivec2(floor(texCoord*Grid.w));
    world=(ivec3(Grid.xyz)+ivec3(pixel.x,0,pixel.y))*4;
    int q[7];evaluateClimate(q);
    int id=biome(q);
    if(id<=0){fragColor=vec4(0);return;}
    vec4 info=texelFetch(Sampler2,ivec2(id&255,id>>8),0);
    float depth=float(q[4])/10000.0+DepthParams.x;
    if(DepthParams.y>0.0 && depth<SUBMERGED_DEPTH_THRESHOLD && info.g==0.0)id|=32768;
    fragColor=vec4(float(id&255)/255.0,float(id>>8)/255.0,0.0,1.0);
}
