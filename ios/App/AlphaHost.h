void AlphaPrepare(const char *directory, const char *kind);
char *AlphaPhase(void);
char *AlphaLink(void);
void AlphaIdentity(void *label, int length, int tablet);
int AlphaShare(void *data, int length, int width, int height, int control);
void AlphaFrame(void *data, int length, int width, int height, int key);
int AlphaNeedsKeyframe(void);
void AlphaStop(void);
