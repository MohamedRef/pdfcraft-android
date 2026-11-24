#pragma once
#include <algorithm>
#include <array>

// The polynomial consumes points along equal x positions in their partition order.
// Changing that order changes the intervening contour samples used in its fit.
namespace folio_curve_order {
template<class Point, std::size_t N>
bool orderPivots(std::array<Point*,N> at) {
    bool moved=false;
    for (std::size_t i=1;i<N;++i) {
        for (std::size_t j=i;j>0 && at[j]->x<at[j-1]->x;--j) {
            std::swap(*at[j],*at[j-1]);moved=true;
        }
    }
    return moved;
}

template<class Point>
bool insertion(Point* begin,Point* end,bool limited) {
    if (end-begin<2) return true;
    int moves=0;
    for (Point* current=begin+1;current<end;++current) {
        if (current->x>=current[-1].x) continue;
        Point value=*current;
        Point* at=current;
        do { *at=at[-1];--at; } while(at>begin && value.x<at[-1].x);
        *at=value;
        if (limited && current-begin>=3 && ++moves==8) return current+1==end;
    }
    return true;
}

template<class Point>
void byX(Point* begin,Point* end) {
    while(end-begin>6) {
        auto length=end-begin;
        Point* middle=begin+length/2;
        Point* last=end-1;
        bool moved=length>=1000?
            orderPivots(std::array<Point*,5>{begin,begin+length/4,middle,middle+length/4,last}):
            orderPivots(std::array<Point*,3>{begin,middle,last});
        Point* left=begin;
        Point* right=last;
        if (left->x>=middle->x) {
            while (--right>left && right->x>=middle->x) {}
            if (right==left) {
                // The pivot is a minimum. Put equal values before the larger partition.
                left=begin+1;right=last;
                if (begin->x>=right->x) {
                    while(left<right && begin->x>=left->x) ++left;
                    if(left==right) return;
                    std::swap(*left++,*right);
                }
                if(left<right)for(;;) {
                    while(begin->x>=left->x) ++left;
                    while(begin->x<(--right)->x) {}
                    if(left>=right) break;
                    std::swap(*left++,*right);
                }
                begin=left;
                continue;
            }
            std::swap(*left,*right);moved=true;
        }
        if(++left<right)for(;;) {
            while(left->x<middle->x) ++left;
            while((--right)->x>=middle->x) {}
            if(left>right) break;
            std::swap(*left,*right);
            if(middle==left) middle=right;
            ++left;moved=true;
        }
        if(left!=middle && middle->x<left->x) {std::swap(*left,*middle);moved=true;}
        if(!moved) {
            bool lower=insertion(begin,left,true);
            bool upper=insertion(left+1,end,true);
            if(lower && upper) return;
            if(lower) {begin=left+1;continue;}
            if(upper) {end=left;continue;}
        }
        if(left-begin<end-left) {
            byX(begin,left);begin=left+1;
        } else {
            byX(left+1,end);end=left;
        }
    }
    insertion(begin,end,false);
}
}
