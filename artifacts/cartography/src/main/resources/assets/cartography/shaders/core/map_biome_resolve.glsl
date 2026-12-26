// BIOME_INTEGER
// BIOME_WATER_DEPTH
// BIOME_ZOOM
void main(){
    ivec2 pixel=ivec2(floor(texCoord*Grid.w));
    ivec3 block=ivec3(int(Grid.x)+pixel.x*int(Grid.y),int(DepthParams.y),int(Grid.z)+pixel.y*int(Grid.y));
    zoomSeed=uvec2(uint(ZoomParts.x)|(uint(ZoomParts.y)<<16u),uint(ZoomParts.z)|(uint(ZoomParts.w)<<16u));
    ivec3 quart=selectQuart(block)-ivec3(QuartOrigin.xyz);
    fragColor=quart.y==0?texelFetch(Sampler0,quart.xz,0):texelFetch(Sampler1,quart.xz,0);
#ifdef BLOCK_WATER_DEPTH
    int id=int(fragColor.r*255.0+0.5)|(int(fragColor.g*255.0+0.5)<<8);
    if(id>0 && texelFetch(Sampler3,ivec2(id&255,id>>8),0).g==0.0){
        world=ivec3(block.x,int(DepthParams.x),block.z);
        if(evaluateWaterDepth()<SUBMERGED_DEPTH_THRESHOLD)fragColor.g+=128.0/255.0;
    }
#endif
}
